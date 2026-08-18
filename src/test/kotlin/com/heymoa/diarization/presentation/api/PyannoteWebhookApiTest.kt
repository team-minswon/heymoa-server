package com.heymoa.diarization.presentation.api

import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.application.DiarizationTurnRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured
import io.restassured.http.ContentType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Value
import java.time.Clock
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * webhook 은 **외부가 부른다.** internal 체인 밖에 있고, 경로가 공개라
 * **서명 검증이 유일한 문지기다.**
 */
class PyannoteWebhookApiTest(
    private val fixtures: Fixtures,
    private val jobRepository: DiarizationJobRepository,
    private val turnRepository: DiarizationTurnRepository,
    private val clock: Clock,
    @Value("\${diarization.pyannote.webhook-secret}") private val secret: String,
) : AbstractApiTest() {
    private fun submittedJob(providerJobId: String): DiarizationJob {
        val note = fixtures.noteOnly()
        return jobRepository.save(
            DiarizationJob.create(requireNotNull(note.id)).apply {
                startAssembling("t", clock.instant().plusSeconds(600))
                recordMerged("notes/x/merged.flac", 16_000, false)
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
        post(body, sign("${at.epochSecond}.$body"), at.epochSecond.toString())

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

    @Test
    fun `업체가 실패해도 확인 대기까지 간다`() {
        // 화자 없이도 흐름이 끝나야 한다. 안 그러면 그 회의가 영영 멈춘다
        val job = submittedJob("p-failed")

        send(failedBody("p-failed")).statusCode(200)

        val reloaded = requireNotNull(jobRepository.findByNoteId(job.noteId))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(reloaded.outcome).isEqualTo(DiarizationOutcome.FAILED)
    }

    @Test
    fun `모르는 잡의 결과도 200이다`() {
        // 4xx 로 답하면 업체가 계속 재전송한다. 재시도해도 결과가 같은 요청이다
        send(failedBody("p-없음")).statusCode(200)
    }

    @Test
    fun `같은 결과를 두 번 받아도 turn 이 안 는다`() {
        val job = submittedJob("p-twice")
        val body = """{"jobId":"p-twice","status":"succeeded","output":{"diarization":[]}}"""

        send(body).statusCode(200)
        send(body).statusCode(200)

        assertThat(turnRepository.countByJobId(requireNotNull(job.id))).isZero()
        assertThat(jobRepository.findByNoteId(job.noteId)?.outcome).isEqualTo(DiarizationOutcome.SUCCEEDED)
    }
}
