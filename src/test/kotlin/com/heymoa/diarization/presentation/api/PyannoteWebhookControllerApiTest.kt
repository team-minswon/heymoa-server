package com.heymoa.diarization.presentation.api

import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.application.DiarizationTurnRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationSegmentMapping
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.diarization.presentation.api.PyannoteWebhookController.Companion.MAX_BODY_BYTES
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.log.StackLogCapture
import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.restassured.RestAssured
import io.restassured.http.ContentType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Value
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * webhook 은 **외부가 부른다.** internal 체인 밖에 있고, 경로가 공개라
 * **서명 검증이 유일한 문지기다.**
 */
class PyannoteWebhookControllerApiTest(
    private val fixtures: Fixtures,
    private val jobRepository: DiarizationJobRepository,
    private val turnRepository: DiarizationTurnRepository,
    private val clock: Clock,
    private val sessionRepository: TranscriptionSessionRepository,
    private val audioObjectRepository: AudioObjectRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    @Value("\${diarization.pyannote.webhook-secret}") private val secret: String,
    private val objectMapper: ObjectMapper,
    private val transactionManager: PlatformTransactionManager,
) : AbstractApiTest() {
    /**
     * 제출까지 끝난 잡. **소리 조각을 같이 남긴다** — 없으면 결과가 와도 합본 계획을 못 만들어
     * turn 이 한 건도 저장되지 않고, 그러면 「두 번 받아도 안 는다」가 0 과 0 을 비교하게 된다.
     */
    private fun submittedJob(providerJobId: String): DiarizationJob {
        val note = fixtures.noteOnly()
        val noteId = requireNotNull(note.id)
        val session = sessionRepository.save(
            TranscriptionSession.create(noteId, null, clock.instant().plusSeconds(600)),
        )
        session.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        sessionRepository.save(session)
        audioObjectRepository.save(
            AudioObject.create(
                transcriptionSessionId = requireNotNull(session.id),
                objectSeq = 0,
                s3Key = "notes/" + noteId + "/sessions/" + session.id + "/000000.pcm",
                bytes = 20L * CaptureContract.SAMPLE_RATE * CaptureContract.BYTES_PER_SAMPLE,
                checksum = "c",
                firstChunkSeq = 0,
                lastChunkSeq = 19,
                captureStartSamples = 0,
            ),
        )
        return jobRepository.save(
            DiarizationJob.create(noteId).apply {
                recordSubmitted(providerJobId, clock.instant())
            },
        )
    }

    private fun post(body: String, signature: String?, timestamp: String?) = RestAssured.given()
        .contentType(ContentType.JSON)
        .apply {
            signature?.let { header("X-Signature", it) }
            timestamp?.let { header("X-Request-Timestamp", it) }
        }
        .body(body)
        .post("/v1/webhooks/pyannote")
        .then()

    private fun sign(payload: String): String = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
        Base64.getEncoder().encodeToString(doFinal(payload.toByteArray()))
    }

    private fun send(body: String, at: Instant = clock.instant()) =
        post(body, sign("v0:${at.epochSecond}:$body"), at.epochSecond.toString())

    private fun failedBody(providerJobId: String) = """{"jobId":"$providerJobId","status":"failed"}"""

    @Test
    fun `서명이 없으면 401이고 아무것도 안 바뀐다`() {
        val job = submittedJob("p-401")

        post(failedBody("p-401"), signature = null, timestamp = null).statusCode(401)

        assertThat(jobRepository.findByNoteId(job.noteId)?.stage).isEqualTo(DiarizationStage.SUBMITTED)
    }

    @Test
    fun `서명이 틀리면 401이다`() {
        submittedJob("p-bad")

        post(failedBody("p-bad"), signature = "aGVsbG8=", timestamp = clock.instant().epochSecond.toString())
            .statusCode(401)
    }

    @Test
    fun `본문이 한 글자라도 다르면 401이다`() {
        // raw body 로 검증한다는 것이 이 테스트의 요지다 — 파싱 뒤 재직렬화하면 여기서 통과한다
        submittedJob("p-tamper")
        val signed = failedBody("p-tamper")

        post(""" $signed""", sign("${clock.instant().epochSecond}.$signed"), clock.instant().epochSecond.toString())
            .statusCode(401)
    }

    // 경로가 공개이고 서명은 본문을 다 읽어야 볼 수 있다. 한도가 없으면 인증 없는 요청이 본문만큼 힙을 쓴다
    @Test
    fun `한도를 넘는 본문은 서명이 맞아도 읽다가 끊고 413 이다`() {
        val job = submittedJob("p-huge")
        val huge = """{"jobId":"p-huge","status":"failed","pad":"${"x".repeat(MAX_BODY_BYTES)}"}"""

        send(huge).statusCode(413)

        assertThat(jobRepository.findByNoteId(job.noteId)?.stage).isEqualTo(DiarizationStage.SUBMITTED)
    }

    // 서명 검증 전의 헤더는 아무나 채운다. 원문을 실으면 개행·긴 문자열로 로그 줄을 꾸밀 수 있다
    @Test
    fun `숫자가 아닌 시각 헤더는 로그에 원문을 남기지 않는다`() {
        val forged = "1700000000 userId=forged"

        StackLogCapture(PyannoteWebhookController::class).use { logs ->
            post(failedBody("p-forged"), signature = "aGVsbG8=", timestamp = forged).statusCode(401)

            val rendered = logs.rendered()
            assertThat(rendered).contains("timestamp=형식오류")
            assertThat(rendered).doesNotContain("forged")
        }
    }

    @Test
    fun `읽지 못한 본문은 400 이고 로그에는 본문 조각이 아니라 예외 이름만 남는다`() {
        // Jackson 오류 메시지는 본문 조각을 싣는다. 로그에 reason 으로 옮기면 그 조각이 Loki 로 간다
        val leak = "민감한본문조각"

        StackLogCapture(PyannoteWebhookController::class).use { logs ->
            send("""{"jobId":"$leak",""").statusCode(400)

            val rendered = logs.rendered()
            assertThat(rendered).contains("exception=")
            assertThat(rendered).doesNotContain(leak)
        }
    }

    @Test
    fun `업체가 실패해도 확인 대기까지 간다`() {
        // 화자 없이도 흐름이 끝나야 한다. 안 그러면 그 회의가 영영 멈춘다
        val job = submittedJob("p-failed")

        send(failedBody("p-failed")).statusCode(200)

        val reloaded = requireNotNull(jobRepository.findByNoteId(job.noteId))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(reloaded.outcome).isEqualTo(DiarizationOutcome.FAILED)
        assertThat(reloaded.mappingResult).isNull()
    }

    @Test
    fun `모르는 잡의 결과도 200이다`() {
        // 4xx 로 답하면 업체가 계속 재전송한다. 재시도해도 결과가 같은 요청이다
        send(failedBody("p-없음")).statusCode(200)
    }

    /**
     * **아무도 말하지 않은 회의는 실패가 아니다.** 실패로 마감하면 화면이 「화자를 나누지
     * 못했습니다」를 띄우는데, 나눌 것이 없었을 뿐이다.
     */
    @Test
    fun `발화가 0건이어도 성공으로 마감한다`() {
        val job = submittedJob("p-empty")

        send("""{"jobId":"p-empty","status":"succeeded","output":{"diarization":[]}}""").statusCode(200)

        val reloaded = requireNotNull(jobRepository.findByNoteId(job.noteId))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(reloaded.outcome).isEqualTo(DiarizationOutcome.SUCCEEDED)
        assertThat(turnRepository.countByJobId(requireNotNull(job.id))).isZero()
        assertThat(mappingsOf(job.noteId)).isEmpty()
    }

    @Test
    fun `같은 결과를 두 번 받아도 turn 이 안 는다`() {
        val job = submittedJob("p-twice")
        val body = """{"jobId":"p-twice","status":"succeeded",""" +
            """"output":{"diarization":[{"speaker":"SPEAKER_00","start":0.0,"end":3.0}]}}"""

        send(body).statusCode(200)
        send(body).statusCode(200)

        // 멱등 가드를 지우면 여기가 2 가 된다. 빈 결과로는 그것이 안 보였다
        assertThat(turnRepository.countByJobId(requireNotNull(job.id))).isEqualTo(1)
        assertThat(jobRepository.findByNoteId(job.noteId)?.outcome).isEqualTo(DiarizationOutcome.SUCCEEDED)
    }

    @Test
    fun `성공 뒤 전사가 추가돼도 재전달이 처리 대상을 넓히지 않습니다`() {
        val job = submittedJob("p-source")
        val sessionId = requireNotNull(sessionRepository.findOpenByNoteId(job.noteId)?.id)
        val first = segmentRepository.save(TranscriptSegment.create(sessionId, job.noteId, 1, "첫 발화", 0, 1_000))
        val body = """{"jobId":"p-source","status":"succeeded",""" +
            """"output":{"diarization":[{"speaker":"SPEAKER_00","start":0.0,"end":3.0}]}}"""

        send(body).statusCode(200)
        val original = requireNotNull(mappingsOf(job.noteId))
        assertThat(original).containsExactly(DiarizationSegmentMapping(requireNotNull(first.id), "A"))
        val later = segmentRepository.save(TranscriptSegment.create(sessionId, job.noteId, 2, "늦은 발화", 1_000, 2_000))

        send(body).statusCode(200)

        assertThat(mappingsOf(job.noteId)).isEqualTo(original)
        assertThat(segmentRepository.findByNoteIdAndId(job.noteId, requireNotNull(later.id))?.speakerLabel).isNull()
    }

    @Test
    fun `빈 업체 결과도 실제 읽은 전사를 미확인 라벨로 보관합니다`() {
        val job = submittedJob("p-empty-source")
        val sessionId = requireNotNull(sessionRepository.findOpenByNoteId(job.noteId)?.id)
        val segment = segmentRepository.save(TranscriptSegment.create(sessionId, job.noteId, 1, "발화", 0, 1_000))

        send("""{"jobId":"p-empty-source","status":"succeeded","output":{"diarization":[]}}""").statusCode(200)

        assertThat(mappingsOf(job.noteId))
            .containsExactly(DiarizationSegmentMapping(requireNotNull(segment.id), null))
    }

    @Test
    fun `결과 본문 없는 성공 신호를 실제 빈 대상으로 저장하지 않습니다`() {
        val job = submittedJob("p-status-only")

        send("""{"jobId":"p-status-only","status":"succeeded"}""").statusCode(200)

        val reloaded = requireNotNull(jobRepository.findByNoteId(job.noteId))
        assertThat(reloaded.outcome).isNull()
        assertThat(reloaded.mappingResult).isNull()
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.SUBMITTED)
    }

    @Test
    fun `출처 없는 과거 성공에 재전달로 대상을 채우지 않습니다`() {
        val job = submittedJob("p-legacy")
        job.awaitReview(DiarizationOutcome.SUCCEEDED)
        jobRepository.save(job)

        send("""{"jobId":"p-legacy","status":"succeeded","output":{"diarization":[]}}""").statusCode(200)

        assertThat(jobRepository.findByNoteId(job.noteId)?.mappingResult).isNull()
    }

    /** 매핑이 안 쓰는 필드도 나중에 다시 볼 수 있어야 한다. 업체는 24시간 뒤 결과를 지운다. */
    @Test
    fun `webhook 원문을 모르는 필드까지 그대로 남긴다`() {
        val job = submittedJob("p-raw")
        val body = """{"jobId":"p-raw","status":"succeeded","warning":"numSpeakers not honored",""" +
            """"output":{"diarization":[{"speaker":"SPEAKER_00","start":0.0,"end":3.0,"confidence":0.91}],""" +
            """"exclusiveDiarization":[{"speaker":"SPEAKER_00","start":0.0,"end":3.0}],"새필드":{"a":1}}}"""

        send(body).statusCode(200)

        val reloaded = requireNotNull(jobRepository.findByNoteId(job.noteId))
        assertThat(objectMapper.readTree(reloaded.rawResult)).isEqualTo(objectMapper.readTree(body))
        assertThat(reloaded.rawResultOrigin).isEqualTo("webhook")
        assertThat(reloaded.rawResultAt).isNotNull()
    }

    @Test
    fun `실패 결과의 원문도 남긴다`() {
        val job = submittedJob("p-raw-failed")

        send(failedBody("p-raw-failed")).statusCode(200)

        val raw = requireNotNull(jobRepository.findByNoteId(job.noteId)?.rawResult)
        assertThat(objectMapper.readTree(raw)).isEqualTo(objectMapper.readTree(failedBody("p-raw-failed")))
    }

    private fun mappingsOf(noteId: String): List<DiarizationSegmentMapping>? =
        TransactionTemplate(transactionManager).execute { jobRepository.findByNoteId(noteId)?.mappingResult }
}
