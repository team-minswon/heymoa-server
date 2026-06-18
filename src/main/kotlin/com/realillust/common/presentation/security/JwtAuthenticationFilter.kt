package com.realillust.common.presentation.security

import com.realillust.auth.application.TokenProvider
import com.realillust.auth.application.exception.BlankTokenException
import com.realillust.auth.application.exception.InvalidTokenException
import com.realillust.auth.application.exception.TokenExpiredException
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.security.core.AuthenticationException
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.web.filter.OncePerRequestFilter

class JwtAuthenticationFilter(
    private val tokenProvider: TokenProvider,
    private val authenticationEntryPoint: AuthenticationEntryPoint,
) : OncePerRequestFilter() {

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        try {
            val token = extractBearerToken(request)

            if (token != null) {
                val claims = parseToken(token)
                val authentication = UserAuthenticationToken.authenticated(claims.userId)
                SecurityContextHolder.getContext().authentication = authentication
            }

            filterChain.doFilter(request, response)
        } catch (e: AuthenticationException) {
            SecurityContextHolder.clearContext()
            authenticationEntryPoint.commence(request, response, e)
        }
    }

    private fun extractBearerToken(request: HttpServletRequest): String? {
        return request.getHeader(HttpHeaders.AUTHORIZATION)
            ?.takeIf { it.startsWith(BEARER_PREFIX, ignoreCase = true) }
            ?.substring(BEARER_PREFIX.length)
            ?.trim()
    }

    private fun parseToken(token: String) = try {
        tokenProvider.parseAccessToken(token)
    } catch (e: BlankTokenException) {
        throw BlankAccessTokenAuthenticationException(e)
    } catch (e: TokenExpiredException) {
        throw AccessTokenExpiredAuthenticationException(e)
    } catch (e: InvalidTokenException) {
        throw InvalidAccessTokenAuthenticationException(e)
    }

    companion object {
        private const val BEARER_PREFIX = "Bearer "
    }
}
