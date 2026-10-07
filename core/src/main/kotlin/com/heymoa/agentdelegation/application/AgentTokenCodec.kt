package com.heymoa.agentdelegation.application

import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class IssuedAgentToken(val token: String, val digest: String, val hint: String)

/**
 * 개인 토큰을 발급·해싱한다. 원문은 만드는 응답 한 번에만 실리고 DB·로그에는 digest 와 앞자리만 남는다 —
 * 초대 토큰([com.heymoa.workspace.application.InvitationTokenCodec])과 같은 방식이다.
 *
 * 앞에 [PREFIX] 를 붙여 유출 스캐너와 사람이 HeyMoa 토큰인 줄 알아보게 한다. [hint] 는 접두어와 무작위
 * 몇 글자라 원문을 다시 만들 수 없다.
 *
 * OAuth access 토큰(APP-886)과 refresh 토큰(APP-887)도 같은 무작위 값에 [OAUTH_PREFIX]·[OAUTH_REFRESH_PREFIX] 를
 * 붙여 만든다. 저장은 SAS 인가 기록이 같은 [digest] 로 하고, `/mcp` 는 접두어로 어느 쪽에서 찾을지 가른다.
 */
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
