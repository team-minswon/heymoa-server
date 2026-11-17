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
        log.info(
            "권한 거절: uri={}, method={}, exception={}",
            request.requestURI,
            request.method,
            accessDeniedException.javaClass.simpleName,
        )

        appResponseWriter.writeError(request, response, AppErrorType.FORBIDDEN)
    }
}
