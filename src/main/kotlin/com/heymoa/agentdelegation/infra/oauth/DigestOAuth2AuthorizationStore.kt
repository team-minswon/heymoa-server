package com.heymoa.agentdelegation.infra.oauth

import com.heymoa.agentdelegation.application.AgentTokenCodec
import org.springframework.security.oauth2.core.OAuth2AccessToken
import org.springframework.security.oauth2.core.OAuth2RefreshToken
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType

/**
 * SAS 인가 기록 저장소를 감싸 인가 코드·토큰 값을 digest 로만 저장하고 digest 로 찾는다(APP-886). 개인 토큰처럼 DB 가 새도
 * 쓸 수 있는 값이 남지 않는다.
 *
 * - 저장할 때 코드·access·refresh 값을 [PREFIX] + SHA-256 hex 로 바꾼다. 표지가 이미 붙은 값은 그대로 둔다 — SAS 는
 *   읽어 온 기록(값이 이미 digest)을 무효로 표시해 다시 저장한다(코드 재사용)
 * - 값으로 찾을 때 받은 값을 **언제나** digest 로 바꿔 찾는다. 에이전트에게 나가는 값은 SAS 가 만든 원문 객체라 영향이 없다
 * - state 는 원문으로 둔다. 브라우저를 한 번 왕복하는 일회값이고, 동의 처리가 주체를 대조하므로 그것만으로 얻는 것이 없다
 *
 * 종류 없이 찾는 호출(토큰 조회·철회)은 닫혀 있어 오지 않는다. 오면 토큰으로 보고 digest 로 찾는다.
 */
class DigestOAuth2AuthorizationStore(
    private val delegate: OAuth2AuthorizationService,
    private val tokenCodec: AgentTokenCodec,
) : OAuth2AuthorizationService {
    override fun save(authorization: OAuth2Authorization) = delegate.save(digested(authorization))

    override fun remove(authorization: OAuth2Authorization) = delegate.remove(authorization)

    override fun findById(id: String): OAuth2Authorization? = delegate.findById(id)

    override fun findByToken(token: String, tokenType: OAuth2TokenType?): OAuth2Authorization? =
        delegate.findByToken(if (tokenType == STATE) token else digestOf(token), tokenType)

    /** 코드·토큰 원문이 저장되는 값. 행을 잠그려고 값으로 찾는 쪽(코드 교환)이 같은 값을 쓴다. */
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

    /** 이미 digest 인 값(읽어 온 기록)은 그대로 둔다. 찾을 때는 이 예외가 없다 — 샌 digest 를 토큰처럼 보내도 맞지 않는다. */
    private fun stored(value: String): String = if (value.startsWith(PREFIX)) value else digestOf(value)

    companion object {
        const val PREFIX = "sha256:"
        private val STATE = OAuth2TokenType(OAuth2ParameterNames.STATE)
    }
}
