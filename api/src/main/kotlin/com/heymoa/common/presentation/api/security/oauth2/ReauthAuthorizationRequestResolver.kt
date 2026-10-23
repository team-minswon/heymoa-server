package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.shared.domain.ReauthPurpose
import com.heymoa.shared.infra.AuthProperties
import jakarta.servlet.http.HttpServletRequest
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.stereotype.Component

/**
 * `?reauth=ACCOUNT_DELETION|WORKSPACE_DELETION` 이 붙은 인가 요청을 재로그인으로 바꾼다(PRO-69, APP-1378).
 *
 * - 누가 시작했는지는 이 요청의 로그인 쿠키로 정한다. 인가 요청 필터는 쿠키 인증 필터보다 앞이라 여기서 직접 읽는다. 쿠키가
 *   없거나 깨졌으면 시작한 사람이 없는 채로 보내고, 콜백이 거절한다
 * - Google 은 `prompt=login`·`max_age` 를 받지 않는다. 계정 선택(`prompt=select_account`)을 띄우고 ID 토큰에 `auth_time`
 *   을 실어 달라고 청한다(`claims`, 콘솔 설정이 켜져 있어야 실린다). 최근 여부는 콜백이 그 값으로 판정한다
 * - 시작한 사람·작업은 인가 요청 속성으로 쿠키 저장소를 거쳐 콜백까지 간다
 */
@Component
class ReauthAuthorizationRequestResolver(
    clients: ClientRegistrationRepository,
    private val jwtDecoder: JwtDecoder,
    private val authProperties: AuthProperties,
) : OAuth2AuthorizationRequestResolver {
    private val delegate = DefaultOAuth2AuthorizationRequestResolver(clients, AUTHORIZATION_BASE_URI)

    override fun resolve(request: HttpServletRequest): OAuth2AuthorizationRequest? =
        delegate.resolve(request)?.let { reauth(request, it) }

    override fun resolve(request: HttpServletRequest, clientRegistrationId: String): OAuth2AuthorizationRequest? =
        delegate.resolve(request, clientRegistrationId)?.let { reauth(request, it) }

    private fun reauth(request: HttpServletRequest, original: OAuth2AuthorizationRequest): OAuth2AuthorizationRequest {
        val purpose = request.getParameter(REAUTH_PARAMETER)
            ?.let { value -> ReauthPurpose.entries.firstOrNull { it.name == value } }
            ?: return original
        val userId = signedInUserId(request)
        return OAuth2AuthorizationRequest.from(original)
            .additionalParameters {
                it[PROMPT] = "select_account"
                it[CLAIMS] = AUTH_TIME_CLAIMS
            }
            .attributes {
                it[PURPOSE_ATTRIBUTE] = purpose.name
                userId?.let { id -> it[USER_ATTRIBUTE] = id }
            }
            .build()
    }

    private fun signedInUserId(request: HttpServletRequest): String? {
        val token = request.cookies?.firstOrNull { it.name == authProperties.accessToken.cookie.name }?.value
            ?.takeIf { it.isNotBlank() } ?: return null
        return try {
            jwtDecoder.decode(token).subject?.takeIf { it.isNotBlank() }
        } catch (_: JwtException) {
            null
        }
    }

    companion object {
        const val AUTHORIZATION_BASE_URI = "/v1/auth/oauth2/authorize"
        const val REAUTH_PARAMETER = "reauth"
        const val PURPOSE_ATTRIBUTE = "reauthPurpose"
        const val USER_ATTRIBUTE = "reauthUserId"
        private const val PROMPT = "prompt"
        private const val CLAIMS = "claims"
        private const val AUTH_TIME_CLAIMS = """{"id_token":{"auth_time":{"essential":true}}}"""
    }
}
