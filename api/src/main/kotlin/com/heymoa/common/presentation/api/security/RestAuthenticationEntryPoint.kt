package com.heymoa.common.presentation.api.security

import com.heymoa.common.presentation.api.logging.MdcRequestFilter
import com.heymoa.common.presentation.api.response.AppErrorType
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.stereotype.Component

@Component
class RestAuthenticationEntryPoint(private val appResponseWriter: AppResponseWriter) : AuthenticationEntryPoint {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authException: AuthenticationException,
    ) {
        log.debug(
            "인증 거절: uri={}, method={}, ua={}, exception={}",
            request.requestURI,
            request.method,
            MDC.get(MdcRequestFilter.USER_AGENT),
            authException.javaClass.simpleName,
        )

        appResponseWriter.writeError(request, response, AppErrorType.UNAUTHORIZED)
    }
}
