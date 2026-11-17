package com.heymoa.diarization.infra.pyannote

import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

class PyannoteWebhookVerifier(private val secret: String, private val tolerance: Duration) {
    // 서명 규격: https://docs.pyannote.ai/webhooks/verifying-webhooks
    fun verify(rawBody: String, signature: String, timestamp: String, now: Instant): Boolean {
        if (secret.isBlank()) return false
        val sentAt = epochSecondOf(timestamp) ?: return false
        if (abs(now.epochSecond - sentAt) > tolerance.toSeconds()) return false

        // 업체 규격대로 서명 대상은 `v0:<타임스탬프>:<원문>` 입니다. 어긋나면 정상 웹훅이 모두 401 이 됩니다.
        val expected = runCatching { hmacSha256("$SIGNATURE_VERSION:$timestamp:$rawBody") }.getOrNull()
            ?: return false
        val actual = decodeSignature(signature) ?: return false
        return MessageDigest.isEqual(expected, actual)
    }

    // pyannote 는 문서의 "seconds" 와 달리 X-Request-Timestamp 를 밀리초로 보냅니다. 서명 대상에는 받은 원문을 그대로 씁니다.
    private fun epochSecondOf(timestamp: String): Long? {
        val value = timestamp.toLongOrNull() ?: return null
        return if (value > MILLIS_THRESHOLD) value / 1_000 else value
    }

    // 문서는 base64 라고 적지만 실제로는 hex 서명이 옵니다. 둘 다 받습니다.
    private fun decodeSignature(signature: String): ByteArray? {
        val trimmed = signature.trim()
        if (trimmed.length == HEX_LENGTH && trimmed.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }) {
            return runCatching {
                ByteArray(HEX_LENGTH / 2) { trimmed.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            }.getOrNull()
        }
        return runCatching { Base64.getDecoder().decode(trimmed) }.getOrNull()
    }

    private fun hmacSha256(payload: String): ByteArray = Mac.getInstance(ALGORITHM).run {
        init(SecretKeySpec(secret.toByteArray(), ALGORITHM))
        doFinal(payload.toByteArray())
    }

    companion object {
        private const val ALGORITHM = "HmacSHA256"

        private const val SIGNATURE_VERSION = "v0"

        private const val HEX_LENGTH = 64

        private const val MILLIS_THRESHOLD = 100_000_000_000L
    }
}
