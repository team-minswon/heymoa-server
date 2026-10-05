package com.heymoa.common.presentation.api.security

import com.heymoa.common.infra.AuthProperties
import com.heymoa.integration.domain.ToolProvider
import jakarta.servlet.http.HttpServletRequest
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver
import org.springframework.stereotype.Component

@Component
class CookieBearerTokenResolver(private val authProperties: AuthProperties) : BearerTokenResolver {
    override fun resolve(request: HttpServletRequest): String? {
        if (request.requestURI == "/v1/auth/desktop/authorize" ||
            (request.method == "GET" && request.requestURI == "/v1/auth/session") ||
            isPublicIntegrationCallback(request) ||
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
    }
}
