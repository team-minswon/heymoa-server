package com.heymoa.common.presentation.api.logging

import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.trace.Span
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

/**
 * OTel 자바 에이전트는 서버 스팬에 `url.query` 를 그대로 싣고 민감 쿼리 목록을 서버 스팬에 넘길 설정이 없어(v2.30) 여기서 덮어씁니다.
 * 보안 체인보다 먼저 돌아야 합니다. 순서가 없으면 맨 뒤라 보안 체인이 먼저 끝낸 요청에는 닿지 않습니다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class UnsubscribeTokenTraceFilter : OncePerRequestFilter() {
    override fun shouldNotFilter(request: HttpServletRequest): Boolean = request.requestURI !in REDACTED_QUERIES

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        Span.current().setAttribute(URL_QUERY, REDACTED_QUERIES.getValue(request.requestURI))
        filterChain.doFilter(request, response)
    }

    companion object {
        const val PATH = "/v1/mail/unsubscribe"
        const val REDACTED = "t=REDACTED"
        val URL_QUERY: AttributeKey<String> = AttributeKey.stringKey("url.query")

        private val REDACTED_QUERIES = mapOf(PATH to REDACTED)
    }
}
