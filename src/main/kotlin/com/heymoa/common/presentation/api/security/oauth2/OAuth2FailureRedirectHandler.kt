package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.security.AuthProperties
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.web.DefaultRedirectStrategy
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder

@Component
class OAuth2FailureRedirectHandler(private val authProperties: AuthProperties) {
    private val redirectStrategy = DefaultRedirectStrategy()

    fun redirect(request: HttpServletRequest, response: HttpServletResponse, errorType: AppErrorType? = null) {
        val builder = UriComponentsBuilder.fromUriString(authProperties.google.failureRedirectUri)
        if (errorType != null) {
            builder.queryParam("error", errorType.name)
        }
        redirectStrategy.sendRedirect(request, response, builder.build().encode().toUriString())
    }
}
