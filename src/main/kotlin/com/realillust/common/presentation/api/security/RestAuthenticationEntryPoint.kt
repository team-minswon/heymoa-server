package com.realillust.common.presentation.api.security

import com.realillust.common.presentation.api.response.AppErrorType
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.stereotype.Component

@Component
class RestAuthenticationEntryPoint(private val securityErrorResponseWriter: SecurityErrorResponseWriter) :
    AuthenticationEntryPoint {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authException: AuthenticationException,
    ) {
        log.warn(
            "인증 실패 uri={}, error={}",
            request.requestURI,
            authException.message,
            authException,
        )

        securityErrorResponseWriter.write(response, AppErrorType.UNAUTHORIZED)
    }
}
