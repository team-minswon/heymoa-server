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
        val sentAt = timestamp.toLongOrNull() ?: return false
        // 재생 공격 — 옛 요청을 다시 보내는 것을 여기서 막는다
        if (abs(now.epochSecond - sentAt) > tolerance.toSeconds()) return false

        // **`v0:` 접두어와 콜론이다.** 업체 계약이 그렇고, 여기가 어긋나면 정상 webhook 이
        // 전부 401 이 된다 — 그런데 워치독이 결과를 주워 와서 **아무 신호도 안 남는다.**
        val expected = runCatching { hmacSha256("$SIGNATURE_VERSION:$timestamp:$rawBody") }.getOrNull()
            ?: return false
        val actual = runCatching { Base64.getDecoder().decode(signature) }.getOrNull() ?: return false
        // 길이가 다르면 isEqual 이 짧게 끝나지만, 그 사실 자체는 비밀이 아니다
        return MessageDigest.isEqual(expected, actual)
    }

    private fun hmacSha256(payload: String): ByteArray = Mac.getInstance(ALGORITHM).run {
        init(SecretKeySpec(secret.toByteArray(), ALGORITHM))
        doFinal(payload.toByteArray())
    }

    companion object {
        private const val ALGORITHM = "HmacSHA256"

        /** 업체가 서명 대상 문자열 앞에 붙이는 버전. 규격이 바뀌면 이 값이 먼저 바뀐다. */
        private const val SIGNATURE_VERSION = "v0"
    }
}
