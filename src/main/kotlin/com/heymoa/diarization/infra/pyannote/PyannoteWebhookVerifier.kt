package com.heymoa.diarization.infra.pyannote

import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/**
 * webhook 이 진짜 pyannote 에서 온 것인지 본다 (APP-419).
 *
 * **경로가 공개다.** ALB 의 default rule 이 조건 없이 앱으로 넘기므로 아무나 POST 할 수
 * 있고, 그래서 **서명 검증이 유일한 문지기다.**
 *
 * 함정 셋이 있고 전부 조용히 통과하거나 조용히 막는다.
 *
 * | 함정 | 무슨 일이 나나 |
 * |---|---|
 * | 객체로 받아서 재직렬화 | 공백·키 순서가 달라져 **서명이 절대 안 맞는다** |
 * | `==` 비교 | 타이밍 공격. 상수 시간 비교를 쓴다 |
 * | 타임스탬프 창 없음 | 옛 요청을 그대로 재생할 수 있다 |
 */
class PyannoteWebhookVerifier(private val secret: String, private val tolerance: Duration) {
    // 서명 규격: https://docs.pyannote.ai/webhooks/verifying-webhooks
    /**
     * @param rawBody **파싱하기 전의 바이트 그대로.** `@RequestBody String` 으로 받는다.
     */
    fun verify(rawBody: String, signature: String, timestamp: String, now: Instant): Boolean {
        if (secret.isBlank()) return false
        val sentAt = epochSecondOf(timestamp) ?: return false
        // 재생 공격 — 옛 요청을 다시 보내는 것을 여기서 막는다
        if (abs(now.epochSecond - sentAt) > tolerance.toSeconds()) return false

        // **`v0:` 접두어와 콜론이다.** 업체 계약이 그렇고, 여기가 어긋나면 정상 webhook 이
        // 전부 401 이 된다 — 그런데 워치독이 결과를 주워 와서 **아무 신호도 안 남는다.**
        val expected = runCatching { hmacSha256("$SIGNATURE_VERSION:$timestamp:$rawBody") }.getOrNull()
            ?: return false
        val actual = decodeSignature(signature) ?: return false
        // 길이가 다르면 isEqual 이 짧게 끝나지만, 그 사실 자체는 비밀이 아니다
        return MessageDigest.isEqual(expected, actual)
    }

    /**
     * **문서는 「seconds」라고 적어 놓고 밀리초를 보낸다.** 초로 읽으면 서기 5만 년이 되어
     * 창 검사에서 전부 걸리고, **HMAC 은 맞는데도 401 이 된다.**
     *
     * 자릿수로 가른다 — 초는 지금 10 자리, 밀리초는 13 자리라 겹칠 일이 없다.
     * **서명 대상 문자열에는 원본을 그대로 쓴다** — 여기서 바꾼 값을 쓰면 서명이 안 맞는다.
     */
    private fun epochSecondOf(timestamp: String): Long? {
        val value = timestamp.toLongOrNull() ?: return null
        return if (value > MILLIS_THRESHOLD) value / 1_000 else value
    }

    /**
     * **업체 문서가 스스로 어긋난다.** 설명은 「Base64 encode the result」인데 코드 예시는
     * 전부 `.hexdigest()` 이고, **실물로 오는 것은 hex 다** — base64 로만 읽다가 정상
     * webhook 을 전부 401 로 튕겼다.
     *
     * 그래서 둘 다 받는다. 업체가 나중에 설명대로 고쳐도 안 깨진다.
     */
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

        /** 업체가 서명 대상 문자열 앞에 붙이는 버전. 규격이 바뀌면 이 값이 먼저 바뀐다. */
        private const val SIGNATURE_VERSION = "v0"

        /** SHA-256 은 32 byte 라 hex 로 64 자다. base64 는 44 자여서 겹치지 않는다. */
        private const val HEX_LENGTH = 64

        /** 초로 이 값을 넘으면 서기 5138 년이다. 넘으면 밀리초로 본다. */
        private const val MILLIS_THRESHOLD = 100_000_000_000L
    }
}
