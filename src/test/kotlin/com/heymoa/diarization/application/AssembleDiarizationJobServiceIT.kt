package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.diarization.infra.DiarizationProperties
import com.heymoa.diarization.infra.pyannote.PyannoteApi
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.mockserver.MockServers
import com.heymoa.transcription.application.AudioIngestHandler
import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.application.AudioObjectStore
import com.heymoa.transcription.application.TranscriptionSessionLifecycleHandler
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.writeBytes

/**
 * **이 유스케이스의 값은 빠르기가 아니라 순서다.**
 *
 * 조립은 몇 분이고 Spring graceful shutdown 은 20초라 **배포할 때마다 반드시 중단된다.**
 * 그래서 「어디까지 갔는지」가 매 단계 DB 에 남아야 하는데, 그 순서를 지키는 것이
 * 여태 하나도 없었다.
 *
 * 서비스를 **손으로 조립한다.** 상태 전이와 계획 만들기는 진짜 빈(=진짜 DB)이고, 바깥
 * 셋(S3 읽기·쓰기·인코딩)만 가짜다. `@MockkBean` 을 쓰면 컨텍스트가 갈라진다
 * (rule `testing`).
 */
class AssembleDiarizationJobServiceIT(
    private val state: DiarizationJobStateHandler,
    private val planFactory: MergePlanFactory,
    private val api: PyannoteApi,
    private val properties: DiarizationProperties,
    private val jobRepository: DiarizationJobRepository,
    private val sessionRepository: TranscriptionSessionRepository,
    private val audioObjectRepository: AudioObjectRepository,
    private val lifecycleHandler: TranscriptionSessionLifecycleHandler,
    private val fixtures: Fixtures,
    private val clock: Clock,
    private val transcriptionProperties: TranscriptionProperties,
) : AbstractIntegrationTest() {
    /** 조각 하나를 읽는 자리. 키에 없는 것을 달라고 하면 그것 자체가 결함이다. */
    private val pieces = mutableMapOf<String, ByteArray>()

    private var sourceFailure: RuntimeException? = null

    private val source = object : MergedAudioSource {
        override fun open(key: String): InputStream {
            sourceFailure?.let { throw it }
            return ByteArrayInputStream(requireNotNull(pieces[key]) { "없는 조각을 읽으려 했습니다: $key" })
        }
    }

    /** 실시간 적재가 쓰는 S3. 올린 바이트는 [pieces] 로 가서 조립이 읽는다. */
    private val audioStore = object : AudioObjectStore {
        val metadata = mutableMapOf<String, Map<String, String>>()
        override val enabled = true

        override fun put(
            key: String,
            audio: ByteArray,
            checksum: String,
            metadata: Map<String, String>,
        ): AudioObjectStore.PutOutcome {
            pieces[key] = audio
            this.metadata[key] = metadata + (AudioObjectStore.CHECKSUM_METADATA_KEY to checksum)
            return AudioObjectStore.PutOutcome.STORED
        }

        override fun list(prefix: String) =
            pieces.filterKeys { it.startsWith(prefix) }.map { AudioObjectStore.Listed(it.key, it.value.size.toLong()) }

        override fun metadata(key: String) = metadata[key]
    }

    private fun audioIngest() = AudioIngestHandler(
        audioStore,
        audioObjectRepository,
        sessionRepository,
        lifecycleHandler,
        transcriptionProperties,
        TranscriptionMetrics(),
    )

    /** 업로드된 키와, **제출 직전에 DB 가 무엇을 알고 있었나**를 남긴다. */
    private val uploaded = mutableListOf<String>()
    private var jobAtPresign: DiarizationJob? = null

    private val store = object : MergedAudioStore {
        override fun upload(key: String, file: Path): String {
            uploaded += key
            return key
        }

        /**
         * **제출 직전의 훅이다.** 요청 본문을 만들 때 불리므로, 이 순간의 행을 읽으면
         * 「업체에 보내기 전에 합본을 남겼나」를 그대로 볼 수 있다.
         */
        override fun presignedGetUrl(key: String, ttl: Duration): String {
            jobAtPresign = jobRepository.findById(requireNotNull(jobId))
            return "https://example.test/$key?sig=1"
        }
    }

    /** PCM 을 그대로 파일로 떨군다. 압축은 `FlacEncoderIT` 가 실물 ffmpeg 으로 본다. */
    private val encoder = object : MergedAudioEncoder {
        override fun <T> encode(feed: (OutputStream) -> Unit, use: (Path) -> T): T {
            val file = createTempFile("assemble-it-", ".pcm")
            return try {
                file.writeBytes(java.io.ByteArrayOutputStream().also(feed).toByteArray())
                use(file)
            } finally {
                file.deleteIfExists()
            }
        }
    }

    private var jobId: String? = null

    private fun service(pyannoteEnabled: Boolean = true) = AssembleDiarizationJobService(
        state = state,
        audioIngest = audioIngest(),
        planFactory = planFactory,
        source = source,
        store = store,
        encoder = encoder,
        api = api,
        properties = if (pyannoteEnabled) {
            properties
        } else {
            properties.copy(pyannote = properties.pyannote.copy(apiKey = ""))
        },
        clock = clock,
    )

    /** 소리 한 조각이 붙은 회의. 조립할 것이 있는 상태다. */
    private fun noteWithAudio(samples: Int = 8_000): String {
        val note = fixtures.noteOnly()
        val noteId = requireNotNull(note.id)
        val session = sessionRepository.save(
            TranscriptionSession.create(noteId, null, clock.instant().plusSeconds(600)),
        )
        session.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        sessionRepository.save(session)
        val sessionId = requireNotNull(session.id)
        val key = "notes/$noteId/sessions/$sessionId/000000.pcm"
        pieces[key] = ByteArray(samples * CaptureContract.BYTES_PER_SAMPLE) { (it % 251).toByte() }
        audioObjectRepository.save(
            AudioObject.create(
                transcriptionSessionId = sessionId,
                objectSeq = 0,
                s3Key = key,
                bytes = pieces.getValue(key).size.toLong(),
                checksum = "c",
                firstChunkSeq = 0,
                lastChunkSeq = 29,
                captureStartSamples = 0,
            ),
        )
        jobId = requireNotNull(jobRepository.save(DiarizationJob.create(noteId)).id)
        return noteId
    }

    /** 소리를 하나도 안 남긴 회의. PRO-31 이전 회의가 전부 여기다. */
    private fun noteWithoutAudio(): String {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        jobId = requireNotNull(jobRepository.save(DiarizationJob.create(noteId)).id)
        return noteId
    }

    private fun reloaded() = requireNotNull(jobRepository.findById(requireNotNull(jobId)))

    private fun enqueueSubmitOk(providerJobId: String) {
        MockServers.pyannote.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"jobId":"$providerJobId","status":"pending"}"""),
        )
    }

    /**
     * 업체에 아무것도 안 갔나. **`requestCount` 를 쓰면 안 된다** — 서버가 클래스 사이에
     * 공유돼 그 값이 JVM 전체 누적이다.
     */
    private fun noRequestArrived(): Boolean = MockServers.pyannote.takeRequest(100, TimeUnit.MILLISECONDS) == null

    @Test
    fun `제출하기 전에 합본 자리를 먼저 남긴다`() {
        noteWithAudio()
        enqueueSubmitOk("p-order")

        assertThat(service()()).isTrue()

        // **제출 직전의 행**. 여기서 죽으면 조립만 다시 하면 된다
        val atPresign = requireNotNull(jobAtPresign)
        assertThat(atPresign.mergedS3Key).isNotNull()
        assertThat(atPresign.providerJobId).isNull()
        assertThat(atPresign.stage).isEqualTo(DiarizationStage.ASSEMBLING)
    }

    @Test
    fun `제출이 끝나면 업체 잡 번호가 남는다`() {
        val noteId = noteWithAudio()
        enqueueSubmitOk("p-submitted")

        service()()

        val job = reloaded()
        assertThat(job.stage).isEqualTo(DiarizationStage.SUBMITTED)
        assertThat(job.providerJobId).isEqualTo("p-submitted")
        assertThat(job.submittedAt).isNotNull()
        assertThat(job.mergedS3Key).isEqualTo("notes/$noteId/merged/${requireNotNull(jobId)}.flac")
        assertThat(job.mergedSamples).isEqualTo(8_000)
        assertThat(uploaded).containsExactly(job.mergedS3Key)
    }

    // 실시간 적재는 S3 에 올린 뒤 ACK 하고 행은 뒤에 남긴다. 그 사이에 서버가 죽으면 브라우저는 이미 지웠고 행은 없다
    @Test
    fun `행을 남기기 전에 서버가 죽어 S3 에만 있는 조각도 합본에 들어간다`() {
        val noteId = noteWithAudio()
        val sessionId = requireNotNull(sessionRepository.findAllByNoteIdOrderByStartedAt(noteId).single().id)
        val dead = audioIngest()
        val tail = SessionAudioBuffer.PendingObject(
            captureStartSamples = 8_000,
            firstChunkSeq = 30,
            lastChunkSeq = 30,
            audio = ByteArray(1_600 * CaptureContract.BYTES_PER_SAMPLE),
        )
        assertThat(dead.put(noteId, sessionId, 1, tail)).isTrue()
        enqueueSubmitOk("p-reconciled")

        service()()

        assertThat(reloaded().mergedSamples).isEqualTo(8_000 + 1_600)
    }

    @Test
    fun `업체에는 서명된 주소와 우리 webhook 주소를 보낸다`() {
        noteWithAudio()
        enqueueSubmitOk("p-body")

        service()()

        val request = requireNotNull(MockServers.pyannote.takeRequest())
        assertThat(request.path).isEqualTo("/diarize")
        assertThat(request.getHeader("Authorization")).startsWith("Bearer ")
        val body = request.body.readUtf8()
        assertThat(body).contains(""""url":"https://example.test/notes/""")
        assertThat(body).contains(""""webhook":"${properties.pyannote.webhookUrl}"""")
        // 참석자 수 힌트를 안 준다 — 틀리면 결과가 더 나빠진다
        assertThat(body).doesNotContain("numSpeakers\":1")
        // 기본 설정은 출력만 늘리는 둘을 켜고, 비운 옵션은 키째 안 보낸다 -- 업체가 null 을 거절할 수 있다
        assertThat(body).contains(""""model":"precision-2"""", """"exclusive":true""", """"turnLevelConfidence":true""")
        assertThat(body).doesNotContain("null", "vadSensitivity", "confidence\"", "minSpeakers", "numSpeakers")
    }

    /** **실패가 아니다.** 조립할 것이 없는 회의도 사람이 볼 차례까지는 가야 흐름이 끝난다. */
    @Test
    fun `소리가 없는 회의는 성공으로 마감하고 업체를 안 부른다`() {
        noteWithoutAudio()

        assertThat(service()()).isTrue()

        val job = reloaded()
        assertThat(job.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(job.outcome).isEqualTo(DiarizationOutcome.SUCCEEDED)
        assertThat(job.mergedS3Key).isNull()
        assertThat(noRequestArrived()).isTrue()
    }

    @Test
    fun `조립이 깨져도 확인 대기까지 보낸다 - 안 그러면 그 회의가 영영 멈춘다`() {
        noteWithAudio()
        sourceFailure = IllegalStateException("조각을 못 읽었습니다")

        assertThat(service()()).isTrue()

        val job = reloaded()
        assertThat(job.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(job.outcome).isEqualTo(DiarizationOutcome.FAILED)
        assertThat(job.failureReason).contains("조각을 못 읽었습니다")
        assertThat(job.leaseOwner).isNull()
        assertThat(noRequestArrived()).isTrue()
    }

    /** 조립은 됐는데 제출에서 깨졌다. **합본은 남는다** — 다시 만들 이유가 없다. */
    @Test
    fun `제출이 깨져도 합본 자리는 남는다`() {
        noteWithAudio()
        MockServers.pyannote.enqueue(MockResponse().setResponseCode(500))

        service()()

        val job = reloaded()
        assertThat(job.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(job.outcome).isEqualTo(DiarizationOutcome.FAILED)
        assertThat(job.mergedS3Key).isNotNull()
        assertThat(job.providerJobId).isNull()
    }

    /**
     * **키가 없으면 시작조차 안 한다.** 조립까지 하고 제출에서 실패하면 디스크만 쓰고
     * 아무것도 안 남는다 — 잡을 집지도 않아야 다음 주기에 그대로 있다.
     */
    @Test
    fun `업체 키가 없으면 잡을 집지 않는다`() {
        noteWithAudio()

        assertThat(service(pyannoteEnabled = false)()).isFalse()

        assertThat(reloaded().stage).isEqualTo(DiarizationStage.READY)
        assertThat(noRequestArrived()).isTrue()
    }

    @Test
    fun `집을 잡이 없으면 아무것도 안 한다`() {
        assertThat(service()()).isFalse()
    }
}
