package com.heymoa.diarization.presentation.api

import com.heymoa.diarization.application.ReceiveDiarizationResultHandler
import com.heymoa.diarization.application.dto.DiarizationApiResult
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.infra.pyannote.PyannoteWebhookVerifier
import com.heymoa.shared.infra.DiarizationProperties
import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper
import java.time.Clock

/**
 * pyannote 가 결과를 밀어 넣는 자리 (APP-419).
 *
 * **internal 체인이 아니다.** 그쪽은 `InternalTokenAuthenticationFilter` 가 막는데
 * 이건 **외부가 부른다.** 대신 ALB default rule 이 조건 없이 넘겨 경로가 공개이므로
 * **서명 검증이 유일한 문지기다.**
 */
@RestController
class PyannoteWebhookController(
    private val receiveDiarizationResult: ReceiveDiarizationResultHandler,
    private val properties: DiarizationProperties,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private val verifier by lazy {
        PyannoteWebhookVerifier(properties.pyannote.webhookSecret, properties.pyannote.signatureTolerance)
    }

    /**
     * **원문 바이트를 직접 읽는다.** 객체로 받으면 Spring 이 파싱한 뒤 재직렬화하면서 공백과 키
     * 순서가 달라져 **서명이 절대 안 맞는다.** 파싱은 검증이 끝난 다음이다.
     */
    @PostMapping("/v1/webhooks/pyannote")
    fun receive(
        request: HttpServletRequest,
        @RequestHeader(name = SIGNATURE_HEADER, required = false) signature: String?,
        @RequestHeader(name = TIMESTAMP_HEADER, required = false) timestamp: String?,
    ): ResponseEntity<Void> {
        // 헤더가 없으면 본문을 읽지 않는다. 경로가 공개라 아무나 큰 본문을 보낼 수 있다
        val rawBody = if (signature == null || timestamp == null) "" else readBounded(request)
        if (rawBody == null) {
            log.warn("화자 분리 웹훅 본문 거절: reason=too_large, contentLength={}", request.contentLengthLong)
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build()
        }
        if (signature == null || timestamp == null ||
            !verifier.verify(rawBody, signature, timestamp, clock.instant())
        ) {
            // 예상된 거절이라 스택트레이스도 본문도 안 남긴다 (rule `logging`).
            // **모양만 남긴다** — 「형식이 다르다」와 「비밀이 다르다」를 가르는 데 이것이
            // 필요하다. 서명도 본문도 안 싣는다
            log.warn(
                "화자 분리 웹훅 서명 검증 거절: signatureLength={}, timestamp={}, nowEpochSec={}, bodyLength={}",
                signature?.length ?: -1,
                // 인증 전 헤더라 원문을 싣지 않는다. 숫자가 아니면 형식이 다르다는 것만 남긴다
                timestamp?.let { if (it.length <= MAX_EPOCH_DIGITS && it.all(Char::isDigit)) it else "형식오류" } ?: "없음",
                clock.instant().epochSecond,
                rawBody.length,
            )
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build()
        }

        val result = runCatching { objectMapper.readValue(rawBody, DiarizationApiResult::class.java) }
            .getOrElse {
                // Jackson 오류 메시지는 본문 조각을 싣는다. 예외 이름만 남긴다
                log.warn("화자 분리 웹훅 본문 거절: exception={}", it.javaClass.simpleName)
                return ResponseEntity.badRequest().build()
            }

        // **터미널이 아니거나 모르는 잡이어도 200 이다.** 4xx 로 답하면 업체가 계속 재전송한다
        runCatching { receiveDiarizationResult.receive(result, rawBody, DiarizationJob.ORIGIN_WEBHOOK) }
            .onFailure { log.error("pyannote webhook 처리에 실패했습니다: providerJobId={}", result.jobId, it) }
        return ResponseEntity.ok().build()
    }

    /**
     * 서명은 본문 전체로 검증하므로 다 읽어야 하는데, 서명을 보기 전이라 누가 보냈는지 모른다. 읽는 양을 묶지 않으면
     * 인증 없는 요청 하나가 본문 크기만큼 힙을 쓴다. 넘으면 null 이다.
     *
     * 넘친 결과를 잃지는 않는다 — 결과 재조회(`RecoverStaleDiarizationJobsService`)가 업체 API 로 다시 가져온다.
     */
    private fun readBounded(request: HttpServletRequest): String? {
        // 밝힌 길이(Content-Length)를 믿지 않고 읽은 양으로 끊는다. 길이를 안 밝힌 요청(chunked)도 같은 길을 탄다
        val bytes = request.inputStream.readNBytes(MAX_BODY_BYTES + 1)
        return if (bytes.size > MAX_BODY_BYTES) null else String(bytes, Charsets.UTF_8)
    }

    companion object {
        private const val SIGNATURE_HEADER = "X-Signature"
        private const val TIMESTAMP_HEADER = "X-Request-Timestamp"

        /** epoch 초·밀리초를 넉넉히 담는 자릿수. */
        private const val MAX_EPOCH_DIGITS = 16

        /** 원문을 보관하는 상한(`DiarizationJob.RAW_RESULT_MAX_BYTES`)의 네 배. 긴 회의의 결과도 이 안이다. */
        const val MAX_BODY_BYTES = 4 * DiarizationJob.RAW_RESULT_MAX_BYTES
    }
}
