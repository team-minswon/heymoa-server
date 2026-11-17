package com.heymoa.agentdelegation.infra.oauth

import com.heymoa.agentdelegation.application.AgentTokenCodec
import org.springframework.security.oauth2.core.OAuth2AccessToken
import org.springframework.security.oauth2.core.OAuth2RefreshToken
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType

class DigestOAuth2AuthorizationStore(
    private val delegate: OAuth2AuthorizationService,
    private val tokenCodec: AgentTokenCodec,
) : OAuth2AuthorizationService {
    override fun save(authorization: OAuth2Authorization) = delegate.save(digested(authorization))

    override fun remove(authorization: OAuth2Authorization) = delegate.remove(authorization)

    override fun findById(id: String): OAuth2Authorization? = delegate.findById(id)

    override fun findByToken(token: String, tokenType: OAuth2TokenType?): OAuth2Authorization? =
        delegate.findByToken(if (tokenType == STATE) token else digestOf(token), tokenType)

    fun digestOf(raw: String): String = PREFIX + tokenCodec.digest(raw)

    private fun digested(authorization: OAuth2Authorization): OAuth2Authorization {
        val builder = OAuth2Authorization.from(authorization)
        authorization.getToken(OAuth2AuthorizationCode::class.java)?.let { code ->
            val token = code.token
            val digested = OAuth2AuthorizationCode(
                stored(token.tokenValue),
                requireNotNull(token.issuedAt),
                requireNotNull(token.expiresAt),
            )
            builder.token(digested) { it.putAll(code.metadata) }
        }
        authorization.accessToken?.let { access ->
            val token = access.token
            val digested = OAuth2AccessToken(
                token.tokenType,
                stored(token.tokenValue),
                token.issuedAt,
                token.expiresAt,
                token.scopes,
            )
            builder.token(digested) { it.putAll(access.metadata) }
        }
        authorization.refreshToken?.let { refresh ->
            val token = refresh.token
            builder.token(OAuth2RefreshToken(stored(token.tokenValue), token.issuedAt, token.expiresAt)) {
                it.putAll(refresh.metadata)
            }
        }
        return builder.build()
    }

    /** 이미 digest 인 값은 그대로 둡니다. SAS 가 읽어 온 기록(값이 이미 digest)을 무효로 표시해 다시 저장하기 때문입니다. */
    private fun stored(value: String): String = if (value.startsWith(PREFIX)) value else digestOf(value)

    companion object {
        const val PREFIX = "sha256:"
        private val STATE = OAuth2TokenType(OAuth2ParameterNames.STATE)
    }
}
