package com.heymoa.common.presentation.api.security

import com.heymoa.common.presentation.api.response.AppErrorType
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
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
        // 인증 거절은 정상 흐름입니다. 보호 API 기본값이 authenticated라 만료된 쿠키로
        // 들어오는 요청마다 전체 스택이 쌓였습니다.
        log.warn("AuthenticationException: {}", authException.message)

        appResponseWriter.writeError(response, AppErrorType.UNAUTHORIZED)
    }
}
