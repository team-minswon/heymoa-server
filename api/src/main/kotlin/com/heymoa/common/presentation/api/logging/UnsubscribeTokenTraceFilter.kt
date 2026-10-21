package com.heymoa.common.presentation.api.logging

import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.trace.Span
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

/**
 * 수신거부 경로의 서버 스팬에서 쿼리(`t=<서명 토큰>`)를 지운다(APP-1311). 이 서버에는 접근 로그가 없고 오류 로그는 경로만 싣지만,
 * OTel 자바 에이전트는 서버 스팬에 `url.query` 를 그대로 싣는다. 에이전트(v2.30)의 민감 쿼리 이름 목록은 서버 스팬에 설정으로
 * 넘길 길이 없어(`HttpServerAttributesExtractorBuilder` 의 기본 목록뿐) 여기서 덮어쓴다.
 *
 * 에이전트가 없는 환경(로컬·테스트)에서는 `Span.current()` 가 아무 일도 하지 않는다.
 */
@Component
class UnsubscribeTokenTraceFilter : OncePerRequestFilter() {
    override fun shouldNotFilter(request: HttpServletRequest): Boolean = request.requestURI != PATH

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        Span.current().setAttribute(URL_QUERY, REDACTED)
        filterChain.doFilter(request, response)
    }

    companion object {
        const val PATH = "/v1/mail/unsubscribe"
        const val REDACTED = "t=REDACTED"
        val URL_QUERY: AttributeKey<String> = AttributeKey.stringKey("url.query")
    }
}
