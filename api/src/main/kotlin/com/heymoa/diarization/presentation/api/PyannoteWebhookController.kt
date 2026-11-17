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

    // 원문 바이트로 서명을 검증합니다. 파싱 뒤 다시 직렬화하면 공백·키 순서가 달라져 서명이 맞지 않습니다.
    @PostMapping("/v1/webhooks/pyannote")
    fun receive(
        request: HttpServletRequest,
        @RequestHeader(name = SIGNATURE_HEADER, required = false) signature: String?,
        @RequestHeader(name = TIMESTAMP_HEADER, required = false) timestamp: String?,
    ): ResponseEntity<Void> {
        val rawBody = if (signature == null || timestamp == null) "" else readBounded(request)
        if (rawBody == null) {
            log.warn("화자 분리 웹훅 본문 거절: reason=too_large, contentLength={}", request.contentLengthLong)
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build()
        }
        if (signature == null || timestamp == null ||
            !verifier.verify(rawBody, signature, timestamp, clock.instant())
        ) {
            log.warn(
                "화자 분리 웹훅 서명 검증 거절: signatureLength={}, timestamp={}, nowEpochSec={}, bodyLength={}",
                signature?.length ?: -1,
                timestamp?.let { if (it.length <= MAX_EPOCH_DIGITS && it.all(Char::isDigit)) it else "형식오류" } ?: "없음",
                clock.instant().epochSecond,
                rawBody.length,
            )
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build()
        }

        val result = runCatching { objectMapper.readValue(rawBody, DiarizationApiResult::class.java) }
            .getOrElse {
                log.warn("화자 분리 웹훅 본문 거절: exception={}", it.javaClass.simpleName)
                return ResponseEntity.badRequest().build()
            }

        // 처리에 실패해도 200 으로 답합니다. 4xx 면 업체가 계속 재전송합니다.
        runCatching { receiveDiarizationResult.receive(result, rawBody, DiarizationJob.ORIGIN_WEBHOOK) }
            .onFailure { log.error("pyannote webhook 처리에 실패했습니다: providerJobId={}", result.jobId, it) }
        return ResponseEntity.ok().build()
    }

    private fun readBounded(request: HttpServletRequest): String? {
        val bytes = request.inputStream.readNBytes(MAX_BODY_BYTES + 1)
        return if (bytes.size > MAX_BODY_BYTES) null else String(bytes, Charsets.UTF_8)
    }

    companion object {
        private const val SIGNATURE_HEADER = "X-Signature"
        private const val TIMESTAMP_HEADER = "X-Request-Timestamp"

        private const val MAX_EPOCH_DIGITS = 16

        const val MAX_BODY_BYTES = 4 * DiarizationJob.RAW_RESULT_MAX_BYTES
    }
}
