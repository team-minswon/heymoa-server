package com.heymoa.integration.infra

import com.heymoa.integration.application.exception.InvalidOAuthStateException
import com.heymoa.integration.domain.ToolProvider
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * OAuth 연동 콜백의 state를 HMAC-SHA256으로 서명한다. userId/provider/nonce를 담아
 * 콜백(permitAll)에서 위변조 없이 userId를 복원한다. nonce는 별도 쿠키와 대조(CSRF/replay 방지).
 */
@Component
class OAuthStateCodec(properties: IntegrationProperties) {
    private val secretKey = SecretKeySpec(properties.state.key.toByteArray(UTF_8), HMAC_ALGORITHM)
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    fun encode(userId: String, provider: ToolProvider, nonce: String): String {
        val payload = "$userId:${provider.name}:$nonce"
        val encoded = encoder.encodeToString(payload.toByteArray(UTF_8))
        return "$encoded.${sign(encoded)}"
    }

    fun decode(state: String): OAuthState {
        val parts = state.split(".")
        if (parts.size != 2) throw InvalidOAuthStateException("state 형식이 올바르지 않습니다.")
        val (encoded, signature) = parts
        if (!MessageDigest.isEqual(sign(encoded).toByteArray(UTF_8), signature.toByteArray(UTF_8))) {
            throw InvalidOAuthStateException("state 서명이 유효하지 않습니다.")
        }
        val payload = runCatching { String(decoder.decode(encoded), UTF_8) }
            .getOrElse { throw InvalidOAuthStateException("state를 해석할 수 없습니다.") }
        val fields = payload.split(":")
        if (fields.size != 3) throw InvalidOAuthStateException("state payload가 올바르지 않습니다.")
        val provider = runCatching { ToolProvider.valueOf(fields[1]) }
            .getOrElse { throw InvalidOAuthStateException("state provider가 올바르지 않습니다.") }
        return OAuthState(userId = fields[0], provider = provider, nonce = fields[2])
    }

    private fun sign(data: String): String {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(secretKey)
        return encoder.encodeToString(mac.doFinal(data.toByteArray(UTF_8)))
    }

    companion object {
        private const val HMAC_ALGORITHM = "HmacSHA256"
    }
}
