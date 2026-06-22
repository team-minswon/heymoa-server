package com.realillust.common.presentation.security

import com.realillust.auth.application.AuthProperties
import jakarta.servlet.http.HttpServletRequest
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver
import org.springframework.stereotype.Component

@Component
class CookieBearerTokenResolver(
    private val authProperties: AuthProperties,
) : BearerTokenResolver {

    override fun resolve(request: HttpServletRequest): String? {
        return request.cookies
            ?.firstOrNull { it.name == authProperties.accessToken.cookie.name }
            ?.value
            ?.takeIf { it.isNotBlank() }
    }
}
