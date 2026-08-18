package com.heymoa.support.acceptance

import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.user.domain.User
import io.restassured.RestAssured
import io.restassured.http.ContentType
import io.restassured.response.ValidatableResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.Clock
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 화자 분리에 관한 인수 테스트 단계.
 *
 * **바깥에서 들어오는 문이 하나 더 있다** — pyannote webhook 은 internal 체인 밖의 공개
 * 경로이고 **서명이 유일한 문지기**라, 여기서 실제로 서명해 부른다.
 *
 * 조각과 잡은 **전제라 DB 에 직접 넣는다.** 조립은 S3 와 ffmpeg 을 타므로 인수 흐름에
 * 못 올리고, 그 자리는 `AssembleDiarizationJobServiceIT` 가 따로 본다.
 */
@Component
class DiarizationSteps(
    private val auth: AcceptanceAuth,
    private val jobRepository: DiarizationJobRepository,
    private val audioObjectRepository: AudioObjectRepository,
    private val clock: Clock,
    @param:Value("\${diarization.pyannote.webhook-secret}") private val 서명키: String,
) {
    // ── 준비 ──────────────────────────────────────────────

    /**
     * 그 세션이 소리를 남긴 것으로 만든다.
     *
     * **조각이 없으면 결과를 받아도 좌표를 못 세운다** — 업체는 초로 주고, 그것을 회의 축으로
     * 되짚는 계획이 조각에서 나온다.
     */
    fun 소리를_남긴다(세션ID: String, 초: Int) {
        audioObjectRepository.save(
            AudioObject.create(
                transcriptionSessionId = 세션ID,
                objectSeq = 0,
                s3Key = "notes/acceptance/sessions/$세션ID/000000.pcm",
                bytes = 초.toLong() * CaptureContract.SAMPLE_RATE * CaptureContract.BYTES_PER_SAMPLE,
                checksum = "c",
                firstChunkSeq = 0,
                lastChunkSeq = 초 - 1,
                captureStartSamples = 0,
            ),
        )
    }

    /** 업체에 제출까지 끝난 잡을 만든다. 조립은 인수 흐름에 못 올린다. */
    fun 업체에_제출된_잡을_만든다(노트ID: String, 업체잡ID: String) {
        jobRepository.save(
            DiarizationJob.create(노트ID).apply {
                startAssembling("acceptance", clock.instant().plusSeconds(600))
                recordMerged("notes/$노트ID/merged/x.flac", 16_000, false)
                recordSubmitted(업체잡ID, clock.instant())
            },
        )
    }

    // ── 실행 ──────────────────────────────────────────────

    /** 업체가 결과를 보낸다. `turn` 은 `(화자, 시작초, 종료초)`다. */
    fun 업체가_화자_결과를_보낸다(업체잡ID: String, vararg turn: Triple<String, Double, Double>): ValidatableResponse {
        val 발화 = turn.joinToString(",") { (화자, 시작, 종료) ->
            """{"speaker":"$화자","start":$시작,"end":$종료}"""
        }
        val 본문 = """{"jobId":"$업체잡ID","status":"succeeded","output":{"diarization":[$발화]}}"""
        val 시각 = clock.instant().epochSecond
        return RestAssured.given()
            .contentType(ContentType.JSON)
            .header("X-Signature", 서명한다("v0:$시각:$본문"))
            .header("X-Request-Timestamp", 시각.toString())
            .body(본문)
            .post("/v1/webhooks/pyannote")
            .then()
    }

    fun 화자에_참석자를_연결한다(사용자: User, 노트ID: String, 라벨: String, 참석자ID: String): ValidatableResponse = auth.로그인한(사용자)
        .contentType(ContentType.JSON)
        .body("""{"userId":"$참석자ID"}""")
        .put("/v1/notes/$노트ID/speakers/$라벨")
        .then()

    private fun 서명한다(payload: String): String = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(서명키.toByteArray(), "HmacSHA256"))
        Base64.getEncoder().encodeToString(doFinal(payload.toByteArray()))
    }
}
