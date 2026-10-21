package com.heymoa.common.presentation.api.security

import com.heymoa.common.presentation.api.response.AppErrorType
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.web.access.AccessDeniedHandler
import org.springframework.stereotype.Component

@Component
class RestAccessDeniedHandler(private val appResponseWriter: AppResponseWriter) : AccessDeniedHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun handle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        accessDeniedException: AccessDeniedException,
    ) {
        // 권한 거절도 정상 흐름입니다. 다만 인증은 됐는데 막힌 것이라 인증 거절보다 드물고,
        // 권한 설계가 어긋났을 때의 단서라 INFO로 둡니다.
        log.info(
            "권한 거절: uri={}, method={}, exception={}",
            request.requestURI,
            request.method,
            accessDeniedException.javaClass.simpleName,
        )

        appResponseWriter.writeError(request, response, AppErrorType.FORBIDDEN)
    }
}
