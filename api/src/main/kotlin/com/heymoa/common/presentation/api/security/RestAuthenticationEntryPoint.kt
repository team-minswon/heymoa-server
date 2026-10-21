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
        // 정상 흐름이라 DEBUG입니다. 보호 API 기본값이 authenticated라 만료·누락 쿠키만으로도
        // 이 경로를 지납니다 — 요청마다 WARN을 남길 사안이 아닙니다. 공격 탐지가 필요하면
        // 개별 로그가 아니라 401 비율·출처별 급증을 지표로 봅니다.
        log.debug(
            "인증 거절: uri={}, method={}, ip={}, ua={}, exception={}",
            request.requestURI,
            request.method,
            MDC.get(MdcRequestFilter.CLIENT_IP),
            MDC.get(MdcRequestFilter.USER_AGENT),
            authException.javaClass.simpleName,
        )

        appResponseWriter.writeError(request, response, AppErrorType.UNAUTHORIZED)
    }
}
