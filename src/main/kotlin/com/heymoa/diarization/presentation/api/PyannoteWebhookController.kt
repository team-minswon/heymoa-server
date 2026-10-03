package com.heymoa.diarization.presentation.api

import com.heymoa.diarization.application.ReceiveDiarizationResultHandler
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.infra.DiarizationProperties
import com.heymoa.diarization.infra.pyannote.PyannoteWebhookVerifier
import com.heymoa.diarization.infra.pyannote.dto.DiarizationApiResult
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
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
     * **`String` 으로 받는다.** 객체로 받으면 Spring 이 파싱한 뒤 재직렬화하면서 공백과 키
     * 순서가 달라져 **서명이 절대 안 맞는다.** 파싱은 검증이 끝난 다음이다.
     */
    @PostMapping("/v1/webhooks/pyannote")
    fun receive(
        @RequestBody rawBody: String,
        @RequestHeader(name = SIGNATURE_HEADER, required = false) signature: String?,
        @RequestHeader(name = TIMESTAMP_HEADER, required = false) timestamp: String?,
    ): ResponseEntity<Void> {
        if (signature == null || timestamp == null ||
            !verifier.verify(rawBody, signature, timestamp, clock.instant())
        ) {
            // 예상된 거절이라 스택트레이스도 본문도 안 남긴다 (rule `logging`).
            // **모양만 남긴다** — 「형식이 다르다」와 「비밀이 다르다」를 가르는 데 이것이
            // 필요하다. 서명도 본문도 안 싣는다
            log.warn(
                "pyannote webhook 서명 검증에 실패했습니다: signatureLength={}, timestamp={}, nowEpochSec={}, bodyLength={}",
                signature?.length ?: -1,
                timestamp ?: "없음",
                clock.instant().epochSecond,
                rawBody.length,
            )
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build()
        }

        val result = runCatching { objectMapper.readValue(rawBody, DiarizationApiResult::class.java) }
            .getOrElse {
                // Jackson 오류 메시지는 본문 조각을 싣는다. 예외 이름만 남긴다
                log.warn("pyannote webhook 본문을 읽지 못했습니다: exception={}", it.javaClass.simpleName)
                return ResponseEntity.badRequest().build()
            }

        // **터미널이 아니거나 모르는 잡이어도 200 이다.** 4xx 로 답하면 업체가 계속 재전송한다
        runCatching { receiveDiarizationResult.receive(result, rawBody, DiarizationJob.ORIGIN_WEBHOOK) }
            .onFailure { log.error("pyannote webhook 처리에 실패했습니다: providerJobId={}", result.jobId, it) }
        return ResponseEntity.ok().build()
    }

    private companion object {
        const val SIGNATURE_HEADER = "X-Signature"
        const val TIMESTAMP_HEADER = "X-Request-Timestamp"
    }
}
