package com.heymoa.agentdelegation.application

import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class IssuedAgentToken(val token: String, val digest: String, val hint: String)

@Component
class AgentTokenCodec {
    private val random = SecureRandom()

    fun issue(): IssuedAgentToken {
        val token = PREFIX + randomValue()
        return IssuedAgentToken(token = token, digest = digest(token), hint = token.take(HINT_LENGTH))
    }

    fun oauthAccessToken(): String = OAUTH_PREFIX + randomValue()

    fun oauthRefreshToken(): String = OAUTH_REFRESH_PREFIX + randomValue()

    fun digest(token: String): String = MessageDigest.getInstance("SHA-256")
        .digest(token.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private fun randomValue(): String {
        val bytes = ByteArray(TOKEN_BYTES).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        const val PREFIX = "hm_"
        const val OAUTH_PREFIX = "hmo_"
        const val OAUTH_REFRESH_PREFIX = "hmr_"
        private const val TOKEN_BYTES = 32
        private const val HINT_LENGTH = 10
    }
}
