package com.realillust.common.presentation.api.security

import com.realillust.common.presentation.api.response.AppErrorType
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.stereotype.Component

@Component
class RestAuthenticationEntryPoint(private val securityErrorResponseWriter: SecurityErrorResponseWriter) :
    AuthenticationEntryPoint {

    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authException: AuthenticationException,
    ) {
        val errorType = when (authException) {
            is AccessTokenExpiredAuthenticationException -> AppErrorType.ACCESS_TOKEN_EXPIRED

            is BlankAccessTokenAuthenticationException,
            is InvalidAccessTokenAuthenticationException,
                -> AppErrorType.INVALID_ACCESS_TOKEN

            else -> AppErrorType.UNAUTHORIZED
        }

        securityErrorResponseWriter.write(response, errorType)
    }
}
