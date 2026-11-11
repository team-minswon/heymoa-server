package com.heymoa.common.presentation.api.security

import com.heymoa.auth.presentation.api.security.RealtimeTicketAuthenticationFilter
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.shared.infra.AuthProperties
import jakarta.servlet.http.HttpServletRequest
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver
import org.springframework.stereotype.Component

@Component
class CookieBearerTokenResolver(private val authProperties: AuthProperties) : BearerTokenResolver {
    override fun resolve(request: HttpServletRequest): String? {
        if (request.requestURI == "/v1/auth/desktop/authorize" ||
            (request.method == "GET" && request.requestURI == "/v1/auth/session") ||
            request.requestURI == MAIL_UNSUBSCRIBE_PATH ||
            (request.method == "GET" && request.requestURI in BILLING_RETURN_PATHS) ||
            // 로그인 왕복은 쿠키 인증을 쓰지 않는다. 탈퇴로 끊긴 쿠키가 남은 기기에서 새로 가입하는 콜백이 401 로 막히지 않게
            // 읽지 않는다(PRO-69)
            request.requestURI.startsWith(OAUTH2_PATH_PREFIX) ||
            isPublicIntegrationCallback(request) ||
            // 연결 티켓이 붙은 소켓 핸드셰이크는 티켓만 본다. 만료된 쿠키가 같이 와도 티켓이 우선한다(APP-1546)
            RealtimeTicketAuthenticationFilter.ticketOf(request) != null ||
            (request.method == "POST" && request.requestURI in ACCESS_TOKEN_FREE_PATHS)
        ) {
            return null
        }

        return request.cookies
            ?.firstOrNull { it.name == authProperties.accessToken.cookie.name }
            ?.value
            ?.takeIf { it.isNotBlank() }
    }

    private fun isPublicIntegrationCallback(request: HttpServletRequest): Boolean {
        if (request.method != "GET") return false
        val path = request.requestURI
        if (!path.startsWith("/v1/integrations/") || !path.endsWith("/callback")) return false
        val provider = path.removePrefix("/v1/integrations/").removeSuffix("/callback")
        return ToolProvider.entries.any { it.name.equals(provider, ignoreCase = true) }
    }

    companion object {
        // 재발급·로그아웃은 access 토큰을 쓰지 않는다. 그런데 쿠키가 있기만 하면 resource server
        // 필터가 검증하고, 깨졌거나 만료돼 있으면 컨트롤러 전에 401을 내 재발급 자체가 막힌다 (APP-599).
        private val ACCESS_TOKEN_FREE_PATHS =
            setOf("/v1/auth/refresh", "/v1/auth/logout", "/v1/auth/desktop/start", "/v1/auth/desktop/exchange")

        // 메일 수신거부는 서명 토큰(`t=`)만으로 끝난다. 만료 쿠키가 붙은 브라우저에서 열어도 401 로 막히지 않게 쿠키를 읽지 않는다(APP-1360)
        private const val MAIL_UNSUBSCRIBE_PATH = "/v1/mail/unsubscribe"

        // 결제 카드 인증 callback 은 PG 에서 돌아온 브라우저가 부른다. 만료 쿠키가 붙어도 401 로 막히지 않게 읽지 않는다(PRO-75)
        private val BILLING_RETURN_PATHS = setOf("/v1/billing/returns/success", "/v1/billing/returns/fail")

        private const val OAUTH2_PATH_PREFIX = "/v1/auth/oauth2/"
    }
}
