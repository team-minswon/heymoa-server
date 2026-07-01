package com.realillust.common.presentation.api.security

import com.realillust.common.presentation.api.response.AppErrorType
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.web.access.AccessDeniedHandler
import org.springframework.stereotype.Component

@Component
class RestAccessDeniedHandler(private val securityErrorResponseWriter: SecurityErrorResponseWriter) :
    AccessDeniedHandler {

    override fun handle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        accessDeniedException: AccessDeniedException,
    ) {
        securityErrorResponseWriter.write(response, AppErrorType.FORBIDDEN)
    }
}
