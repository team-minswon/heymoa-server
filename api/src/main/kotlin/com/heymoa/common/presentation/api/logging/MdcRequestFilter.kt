package com.heymoa.common.presentation.api.logging

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.util.UUID

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class MdcRequestFilter : OncePerRequestFilter() {

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val requestId = request.getHeader(REQUEST_ID_HEADER)
            ?.takeIf { it.isNotBlank() }
            ?.take(MAX_REQUEST_ID_LENGTH)
            ?: UUID.randomUUID().toString().replace("-", "").take(GENERATED_REQUEST_ID_LENGTH)

        MDC.put(REQUEST_ID, requestId)
        request.getHeader("User-Agent")?.take(MAX_USER_AGENT_LENGTH)?.let { MDC.put(USER_AGENT, it) }

        try {
            filterChain.doFilter(request, response)
        } finally {
            MDC.remove(REQUEST_ID)
            MDC.remove(USER_AGENT)
            LogContextInterceptor.clear()
        }
    }

    companion object {
        const val REQUEST_ID = "requestId"
        const val USER_AGENT = "userAgent"

        private const val REQUEST_ID_HEADER = "X-Request-Id"
        private const val MAX_REQUEST_ID_LENGTH = 64

        private const val GENERATED_REQUEST_ID_LENGTH = 16
        private const val MAX_USER_AGENT_LENGTH = 200
    }
}
