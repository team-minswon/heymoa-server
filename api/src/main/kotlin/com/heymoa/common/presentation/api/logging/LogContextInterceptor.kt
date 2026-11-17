package com.heymoa.common.presentation.api.logging

import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.shared.application.LogContext
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.HandlerMapping
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/**
 * 필터가 아니라 인터셉터인 이유는 인증과 경로 변수가 필터 시점에 정해지지 않아서입니다.
 * 지우는 것은 [afterCompletion] 과 [MdcRequestFilter] 둘입니다. 비동기 재디스패치(SSE)에는 필터가 안 돌고, 비동기를 시작한 첫 디스패치에는 `afterCompletion` 이
 * 안 불립니다.
 */
@Component
class LogContextInterceptor :
    HandlerInterceptor,
    WebMvcConfigurer {

    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(this)
    }

    override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
        (SecurityContextHolder.getContext().authentication?.principal as? UserPrincipal)
            ?.let { MDC.put(LogContext.USER_ID, it.userId) }
        @Suppress("UNCHECKED_CAST")
        val variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) as? Map<String, String>
        variables?.get(LogContext.NOTE_ID)?.let { MDC.put(LogContext.NOTE_ID, it.take(MAX_ID_LENGTH)) }
        variables?.get(LogContext.WORKSPACE_ID)?.let { MDC.put(LogContext.WORKSPACE_ID, it.take(MAX_ID_LENGTH)) }
        return true
    }

    override fun afterCompletion(
        request: HttpServletRequest,
        response: HttpServletResponse,
        handler: Any,
        ex: Exception?,
    ) = clear()

    companion object {
        private const val MAX_ID_LENGTH = 32

        fun clear() {
            MDC.remove(LogContext.USER_ID)
            MDC.remove(LogContext.NOTE_ID)
            MDC.remove(LogContext.WORKSPACE_ID)
        }
    }
}
