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
            request.requestURI.startsWith(OAUTH2_PATH_PREFIX) ||
            isPublicIntegrationCallback(request) ||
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
        // 쿠키가 있기만 하면 resource server 필터가 검증해, 깨졌거나 만료된 쿠키면 컨트롤러 전에 401 을 냅니다. 그래서 access 토큰을 안 쓰는 경로는 쿠키를 읽지 않습니다
        private val ACCESS_TOKEN_FREE_PATHS =
            setOf("/v1/auth/refresh", "/v1/auth/logout", "/v1/auth/desktop/start", "/v1/auth/desktop/exchange")

        private const val MAIL_UNSUBSCRIBE_PATH = "/v1/mail/unsubscribe"

        private const val OAUTH2_PATH_PREFIX = "/v1/auth/oauth2/"
    }
}
