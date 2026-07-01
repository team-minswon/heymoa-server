package com.realillust.common.presentation.api.security.apikey

import com.realillust.apikey.application.ApiKeyAuthenticator
import com.realillust.apikey.application.exception.ApiKeyAuthenticationException
import com.realillust.common.presentation.api.response.AppErrorType
import com.realillust.common.presentation.api.security.SecurityErrorResponseWriter
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
class ApiKeyAuthenticationFilter(
    private val apiKeyAuthenticator: ApiKeyAuthenticator,
    private val securityErrorResponseWriter: SecurityErrorResponseWriter,
) : OncePerRequestFilter() {

    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.servletPath
        return path != ANALYSIS_API_PATH_PREFIX && !path.startsWith("$ANALYSIS_API_PATH_PREFIX/")
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val secretKey = resolveBearerToken(request)
        if (secretKey == null) {
            securityErrorResponseWriter.write(response, AppErrorType.API_KEY_AUTHENTICATION_FAILED)
            return
        }

        try {
            val result = apiKeyAuthenticator.authenticate(secretKey)
            val principal = ApiKeyPrincipal(
                organizationId = result.organizationId,
                apiKeyId = result.apiKeyId,
                keyId = result.keyId,
            )
            SecurityContextHolder.getContext().authentication = ApiKeyAuthenticationToken.authenticated(principal)
            filterChain.doFilter(request, response)
        } catch (e: ApiKeyAuthenticationException) {
            SecurityContextHolder.clearContext()
            securityErrorResponseWriter.write(response, AppErrorType.API_KEY_AUTHENTICATION_FAILED)
        }
    }

    private fun resolveBearerToken(request: HttpServletRequest): String? {
        val authorization = request.getHeader(HttpHeaders.AUTHORIZATION)?.trim()
            ?: return null
        if (!authorization.startsWith(BEARER_PREFIX, ignoreCase = true)) {
            return null
        }
        return authorization.substring(BEARER_PREFIX.length).trim().takeIf { it.isNotBlank() }
    }

    companion object {
        private const val BEARER_PREFIX = "Bearer "
        private const val ANALYSIS_API_PATH_PREFIX = "/v1/analyses"
    }
}
