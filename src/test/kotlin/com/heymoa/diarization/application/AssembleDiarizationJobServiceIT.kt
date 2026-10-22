package com.heymoa.diarization.application

import ch.qos.logback.classic.Level
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.diarization.infra.pyannote.PyannoteApi
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.shared.application.AudioObjectStore
import com.heymoa.shared.infra.DiarizationProperties
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.log.LogCapture
import com.heymoa.support.mockserver.MockServers
import com.heymoa.transcription.application.AudioIngestHandler
import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.application.TranscriptionMetrics
import com.heymoa.transcription.application.TranscriptionSessionLifecycleHandler
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.workspace.domain.WorkspaceMemberRole
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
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
    private val noteRepository: NoteRepository,
    private val noteParticipantRepository: NoteParticipantRepository,
    private val createJobOnMeetingEnd: CreateDiarizationJobOnMeetingEnd,
    private val jdbcTemplate: JdbcTemplate,
    private val deleteNoteService: DeleteNoteService,
    private val outboxEvents: OutboxEventStore,
) : AbstractIntegrationTest() {
    /** 조각 하나를 읽는 자리. 키에 없는 것을 달라고 하면 그것 자체가 결함이다. */
    private val pieces = mutableMapOf<String, ByteArray>()

    private var sourceFailure: RuntimeException? = null

    /** 조각을 읽기 직전·합본을 올린 직후. 노트 삭제가 끼어드는 자리다. */
    private var beforeOpen: (() -> Unit)? = null
    private var afterUpload: (() -> Unit)? = null

    private val source = object : MergedAudioSource {
        override fun open(key: String): InputStream {
            beforeOpen?.invoke()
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

        override fun delete(keys: List<String>) = throw UnsupportedOperationException()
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
    private val deleted = mutableListOf<String>()
    private var jobAtPresign: DiarizationJob? = null

    /** 합본을 기록한 뒤, 업체에 보내기 전. 서명 URL 을 만드는 자리가 그 사이에 있다. */
    private var presignFailure: RuntimeException? = null
    private var beforePresign: (() -> Unit)? = null

    private val store = object : MergedAudioStore {
        override fun upload(key: String, file: Path): String {
            uploaded += key
            afterUpload?.invoke()
            return key
        }

        override fun delete(key: String) {
            deleted += key
        }

        /**
         * **제출 직전의 훅이다.** 요청 본문을 만들 때 불리므로, 이 순간의 행을 읽으면
         * 「업체에 보내기 전에 합본을 남겼나」를 그대로 볼 수 있다.
         */
        override fun presignedGetUrl(key: String, ttl: Duration): String {
            beforePresign?.invoke()
            jobAtPresign = jobRepository.findById(requireNotNull(jobId))
            presignFailure?.let { throw it }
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

    private fun service(
        pyannoteEnabled: Boolean = true,
        options: DiarizationProperties.DiarizeOptions = properties.pyannote.options,
    ) = AssembleDiarizationJobService(
        state = state,
        audioIngest = audioIngest(),
        planFactory = planFactory,
        source = source,
        store = store,
        encoder = encoder,
        api = api,
        properties = properties.copy(
            pyannote = properties.pyannote.copy(
                apiKey = if (pyannoteEnabled) properties.pyannote.apiKey else "",
                options = options,
            ),
        ),
        clock = clock,
    )

    /** 소리 한 조각이 붙은 회의. 조립할 것이 있는 상태다. */
    private fun noteWithAudio(
        samples: Int = 8_000,
        participantCount: Int? = null,
        note: Note = fixtures.noteOnly(),
    ): String {
        val noteId = audioOnly(samples, note)
        jobId = requireNotNull(jobRepository.save(DiarizationJob.create(noteId, participantCount)).id)
        return noteId
    }

    /** 소리만 붙은 회의. 잡은 부르는 쪽이 만든다. */
    private fun audioOnly(samples: Int = 8_000, note: Note = fixtures.noteOnly()): String {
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
        assertThat(body).contains(""""model":"precision-3"""", """"exclusive":true""", """"turnLevelConfidence":true""")
        assertThat(body).doesNotContain("null", "vadSensitivity", "confidence\"", "minSpeakers", "numSpeakers")
    }

    /** 제한 시간이 있어야 한다 -- 제출 전에 깨지면 서비스가 삼키고 끝나 요청이 영영 안 온다. */
    private fun submittedBody(): String =
        requireNotNull(MockServers.pyannote.takeRequest(5, TimeUnit.SECONDS)) { "제출 요청이 안 왔습니다" }.body.readUtf8()

    @Test
    fun `참여자가 셋이면 화자 상한 3 을 싣는다`() {
        noteWithAudio(participantCount = 3)
        enqueueSubmitOk("p-max3")

        service()()

        val body = submittedBody()
        assertThat(body).contains(""""maxSpeakers":3""")
        assertThat(body).doesNotContain("numSpeakers", "minSpeakers")
    }

    @Test
    fun `참여자가 둘이면 화자 상한 2 를 싣는다`() {
        noteWithAudio(participantCount = 2)
        enqueueSubmitOk("p-max2")

        service()()

        assertThat(submittedBody()).contains(""""maxSpeakers":2""")
    }

    // 종료 확인창이 참여자를 직접 확인받으므로 한 명이면 말한 사람이 한 명이라는 답이다 (APP-1104)
    @Test
    fun `참여자가 한 명이면 화자 상한 1 을 싣는다`() {
        noteWithAudio(participantCount = 1)
        enqueueSubmitOk("p-max1")

        service()()

        assertThat(submittedBody()).contains(""""maxSpeakers":1""")
    }

    @Test
    fun `참여자가 없으면 화자 상한을 안 싣는다`() {
        noteWithAudio(participantCount = 0)
        enqueueSubmitOk("p-max0")

        service()()

        assertThat(submittedBody()).doesNotContain("maxSpeakers")
    }

    // 업체는 numSpeakers 와 min/max 를 같이 받으면 거절한다. 사람이 넣은 값이 이긴다
    @Test
    fun `화자 수 환경변수가 있으면 회의별 상한을 안 싣는다`() {
        noteWithAudio(participantCount = 3)
        enqueueSubmitOk("p-num")

        service(options = properties.pyannote.options.copy(numSpeakers = 4))()

        val body = submittedBody()
        assertThat(body).contains(""""numSpeakers":4""")
        assertThat(body).doesNotContain("maxSpeakers", "minSpeakers")
    }

    @Test
    fun `화자 하한 환경변수가 있으면 회의별 상한을 안 싣는다`() {
        noteWithAudio(participantCount = 3)
        enqueueSubmitOk("p-env-min")

        service(options = properties.pyannote.options.copy(minSpeakers = 2))()

        val body = submittedBody()
        assertThat(body).contains(""""minSpeakers":2""")
        assertThat(body).doesNotContain("maxSpeakers")
    }

    /**
     * **다시 집혀도 잡을 만든 순간의 수를 보낸다.** 조립은 배포마다 끊겨 다시 집히는데, 그 사이
     * 참여자를 고쳤다고 값이 바뀌면 같은 회의가 시도마다 다른 요청이 된다.
     */
    @Test
    fun `잡을 만든 뒤 참여자가 바뀌어도 다시 집힌 제출은 잡을 만들 때의 수를 싣는다`() {
        val noteId = audioOnly()
        noteRepository.save(requireNotNull(noteRepository.findById(noteId)).also { it.markAudioRetained() })
        participants(noteId, 3)
        createJobOnMeetingEnd.on(NoteMeetingEndedEvent(noteId))
        jobId = requireNotNull(jobRepository.findByNoteId(noteId)?.id)
        // 앞선 시도가 배포로 조립 중에 끊겼고 lease 가 만료됐다
        val first = requireNotNull(state.claim())
        jdbcTemplate.update(
            "UPDATE diarization_jobs SET lease_expires_at = ? WHERE id = ?",
            java.sql.Timestamp.from(clock.instant().minusSeconds(60)),
            first.jobId,
        )
        participants(noteId, 2)
        enqueueSubmitOk("p-reclaimed")

        service()()

        assertThat(submittedBody()).contains(""""maxSpeakers":3""")
    }

    private fun participants(noteId: String, count: Int) {
        noteParticipantRepository.saveAll(
            List(count) {
                NoteParticipant.member(noteId, requireNotNull(fixtures.user().id))
            },
        )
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

    private fun deleteNote(noteId: String) = jdbcTemplate.update("DELETE FROM notes WHERE id = ?", noteId)

    @Test
    fun `합본을 올리는 사이 노트가 지워졌으면 올린 합본을 지우고 제출하지 않는다`() {
        val noteId = noteWithAudio()
        afterUpload = { deleteNote(noteId) }

        LogCapture(AssembleDiarizationJobService::class).use { log ->
            service()()

            assertThat(log.lines("합본 삭제 완료", Level.INFO)).hasSize(1)
            assertThat(log.lines("화자 분리 제출 건너뜀")).isEmpty()
        }
        assertThat(deleted).containsExactlyElementsOf(uploaded)
        assertThat(noRequestArrived()).isTrue()
    }

    @Test
    fun `조립 중 노트가 지워져 조각을 못 읽으면 ERROR 없이 끝내고 합본 자리를 지운다`() {
        val noteId = noteWithAudio()
        beforeOpen = { deleteNote(noteId) }
        sourceFailure = IllegalStateException("NoSuchKey")

        LogCapture(AssembleDiarizationJobService::class).use { log ->
            assertThat(service()()).isTrue()

            assertThat(log.lines("화자 분리 조립 실패")).isEmpty()
            assertThat(log.lines("화자 분리 조립 건너뜀", Level.INFO)).hasSize(1)
        }
        assertThat(deleted).containsExactly("notes/$noteId/merged/${requireNotNull(jobId)}.flac")
    }

    /**
     * 위 둘은 SQL 로 노트를 지운다. 여기는 **실제 삭제 서비스**가 다른 스레드에서 조립이 합본을 올린 순간에 커밋한다 —
     * 정리 아웃박스 둘이 남고, 조립은 기록에 실패해 올린 합본을 스스로 지우며 업체에는 아무것도 안 간다.
     */
    @Test
    fun `조립 스레드가 합본을 올린 순간 노트 삭제가 커밋되면 합본을 지우고 업체에 제출하지 않는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        noteWithAudio(note = f.note)
        val uploadedSignal = CountDownLatch(1)
        val resume = CountDownLatch(1)
        afterUpload = {
            uploadedSignal.countDown()
            check(resume.await(10, TimeUnit.SECONDS)) { "삭제가 끝나지 않았습니다." }
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val assembling = executor.submit<Boolean> { service()() }
            assertThat(uploadedSignal.await(10, TimeUnit.SECONDS)).isTrue()

            deleteNoteService(f.userId, f.noteId)
            resume.countDown()

            assertThat(assembling.get(20, TimeUnit.SECONDS)).isTrue()
        } finally {
            executor.shutdownNow()
        }
        assertThat(uploaded).hasSize(1)
        assertThat(deleted).containsExactlyElementsOf(uploaded)
        assertThat(jobRepository.findById(requireNotNull(jobId))).isNull()
        assertThat(noRequestArrived()).isTrue()
        assertThat(
            outboxEvents.findAll().filter {
                it.aggregateId == f.noteId && it.eventType == NoteOutboxEvent.NOTE_AUDIO_PURGE.name
            },
        ).hasSize(2)
    }

    /** 합본 기록 뒤 서명하는 사이 실제 삭제 서비스가 노트를 지웠다. 삭제된 회의 녹음이 업체로 나가면 안 된다(APP-1390). */
    @Test
    fun `합본 기록 뒤 제출 전에 노트가 지워지면 합본을 지우고 업체에 제출하지 않는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        noteWithAudio(note = f.note)
        beforePresign = {
            beforePresign = null
            deleteNoteService(f.userId, f.noteId)
        }

        LogCapture(AssembleDiarizationJobService::class).use { log ->
            assertThat(service()()).isTrue()

            assertThat(log.lines("화자 분리 제출 기록 실패")).isEmpty()
            assertThat(log.lines("합본 삭제 완료", Level.INFO)).hasSize(1)
        }
        assertThat(deleted).containsExactlyElementsOf(uploaded)
        assertThat(noRequestArrived()).isTrue()
    }

    /** 확인 뒤 업체 호출 도중 지워진 창. 업체는 받았지만 정상 삭제라 ERROR 가 아니고 합본은 지운다(APP-1390). */
    @Test
    fun `업체 제출 도중 노트가 지워지면 ERROR 없이 합본을 지운다`() {
        val noteId = noteWithAudio()
        MockServers.pyannote.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"jobId":"p-deleted-mid-submit","status":"pending"}""")
                .setHeadersDelay(2, TimeUnit.SECONDS),
        )

        LogCapture(AssembleDiarizationJobService::class).use { log ->
            val executor = Executors.newSingleThreadExecutor()
            try {
                val assembling = executor.submit<Boolean> { service()() }
                requireNotNull(MockServers.pyannote.takeRequest(10, TimeUnit.SECONDS)) { "제출 요청이 안 왔습니다" }
                deleteNote(noteId)

                assertThat(assembling.get(20, TimeUnit.SECONDS)).isTrue()
            } finally {
                executor.shutdownNow()
            }

            assertThat(log.lines("화자 분리 제출 기록 실패")).isEmpty()
            assertThat(log.lines("화자 분리 제출 기록 건너뜀", Level.INFO)).hasSize(1)
        }
        assertThat(deleted).containsExactlyElementsOf(uploaded)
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
     * 배포 종료가 업체 제출 HTTP 호출 도중 조립 스레드를 끊었다. 업체는 이미 받았을 수 있으므로 다시 내면 과금이
     * 두 번 나가고 첫 업체 잡 번호는 영영 모른다. 실제 소켓과 실제 인터럽트로 본다.
     */
    @Test
    fun `제출 호출 도중 종료 인터럽트를 맞으면 다시 제출하지 않고 실패로 마감한다`() {
        noteWithAudio()
        MockServers.pyannote.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"jobId":"p-lost","status":"pending"}""")
                .setHeadersDelay(30, TimeUnit.SECONDS),
        )
        val worker = Thread { service()() }
        worker.start()
        requireNotNull(MockServers.pyannote.takeRequest(10, TimeUnit.SECONDS)) { "제출 요청이 안 왔습니다" }

        worker.interrupt()
        worker.join(10_000)
        assertThat(worker.isAlive).isFalse()

        val job = reloaded()
        assertThat(job.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(job.outcome).isEqualTo(DiarizationOutcome.FAILED)
        assertThat(job.leaseOwner).isNull()
        // 다음 주기가 집을 것이 없어야 한다. 집으면 같은 회의를 두 번 낸다
        enqueueSubmitOk("p-second")
        assertThat(service()()).isFalse()
        assertThat(noRequestArrived()).isTrue()
    }

    /** 합본은 기록했지만 업체에는 아무것도 안 갔다. 실패로 굳히면 결과를 잃는다 — 조립만 다시 하면 된다. */
    @Test
    fun `합본 기록 뒤 제출 전에 종료 인터럽트를 맞으면 lease 를 놓고 다시 집혀 한 번만 제출한다`() {
        noteWithAudio()
        presignFailure = RuntimeException("자격증명 조회 중단", InterruptedException())

        assertThat(service()()).isFalse()
        assertThat(Thread.interrupted()).isTrue()

        assertThat(requireNotNull(jobAtPresign).mergedS3Key).isNotNull()
        assertThat(reloaded().stage).isEqualTo(DiarizationStage.READY)
        assertThat(noRequestArrived()).isTrue()

        presignFailure = null
        enqueueSubmitOk("p-after-presign")
        assertThat(service()()).isTrue()

        assertThat(reloaded().providerJobId).isEqualTo("p-after-presign")
        assertThat(MockServers.pyannote.takeRequest(1, TimeUnit.SECONDS)).isNotNull()
        assertThat(noRequestArrived()).isTrue()
    }

    /**
     * 앞선 시도가 합본을 남긴 채 lease 를 놓았다(차단기가 제출을 막음). 다음 시도가 조립 중에 끊기면 그것은 제출 전이라
     * 놓아서 다시 집혀야 하고, 다시 집힌 시도는 한 번만 낸다.
     */
    @Test
    fun `조립 중 종료 인터럽트는 앞선 시도가 합본을 남겼어도 lease 를 놓고 다시 집혀 한 번만 제출한다`() {
        noteWithAudio()
        val earlier = requireNotNull(state.claim())
        assertThat(state.recordMerged(earlier.jobId, earlier.owner, "notes/earlier.flac", 8_000)).isTrue()
        state.releaseLease(earlier.jobId, earlier.owner)
        sourceFailure = RuntimeException("읽기 중단", InterruptedException())

        assertThat(service()()).isFalse()
        assertThat(Thread.interrupted()).isTrue()

        assertThat(reloaded().stage).isEqualTo(DiarizationStage.READY)
        assertThat(reloaded().leaseOwner).isNull()

        sourceFailure = null
        enqueueSubmitOk("p-resumed")
        assertThat(service()()).isTrue()

        assertThat(reloaded().providerJobId).isEqualTo("p-resumed")
        assertThat(MockServers.pyannote.takeRequest(1, TimeUnit.SECONDS)).isNotNull()
        assertThat(noRequestArrived()).isTrue()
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
