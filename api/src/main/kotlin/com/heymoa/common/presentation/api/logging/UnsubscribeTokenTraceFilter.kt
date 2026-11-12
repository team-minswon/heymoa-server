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
 * 수신거부 경로의 서버 스팬에서 쿼리(`t=<서명 토큰>`)를 지운다(APP-1311). 이 서버에는 접근 로그가 없고 오류 로그는 경로만 싣지만,
 * OTel 자바 에이전트는 서버 스팬에 `url.query` 를 그대로 싣는다. 에이전트(v2.30)의 민감 쿼리 이름 목록은 서버 스팬에 설정으로
 * 넘길 길이 없어(`HttpServerAttributesExtractorBuilder` 의 기본 목록뿐) 여기서 덮어쓴다.
 *
 * **보안 체인보다 먼저 돈다**(APP-1360). 순서가 없으면 맨 뒤라, 보안 체인이 401 등으로 먼저 끝낸 요청은 여기 닿지 않아 토큰이
 * 스팬에 그대로 남았다.
 *
 * 결제 카드 인증 callback(PRO-75)도 같은 이유로 지운다. 그 query 에는 state·setupId 가, GET 복귀면 빌링키·customerKey 도 실린다.
 *
 * 에이전트가 없는 환경(로컬·테스트)에서는 `Span.current()` 가 아무 일도 하지 않는다.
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
        const val BILLING_REDACTED = "REDACTED"
        val URL_QUERY: AttributeKey<String> = AttributeKey.stringKey("url.query")

        private val REDACTED_QUERIES = mapOf(
            PATH to REDACTED,
            "/v1/billing/returns/success" to BILLING_REDACTED,
            "/v1/billing/returns/fail" to BILLING_REDACTED,
        )
    }
}
