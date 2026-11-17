package com.heymoa.agentdelegation.presentation.oauth

import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.security.AppResponseWriter
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpMethod
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
import org.springframework.security.web.util.matcher.OrRequestMatcher
import org.springframework.web.filter.OncePerRequestFilter

/**
 * 동의 제출(`POST /oauth2/authorize`)은 SAS 인가 엔드포인트 필터가 권한 검사보다 먼저 처리해 `authorizeHttpRequests` 로는
 * 막히지 않아 그 앞에서 막습니다. 경로는 SAS 와 같은 매처로 봅니다. 문자열 비교면 `/oauth2/%61uthorize` 가 지나갑니다.
 * 스프링 빈이 아닙니다(빈 Filter 는 모든 요청에 등록됩니다).
 */
class AgentOAuthClosedEndpointsFilter(private val responseWriter: AppResponseWriter) : OncePerRequestFilter() {
    private val closed = OrRequestMatcher(
        listOf(PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, AUTHORIZE_PATH)) +
            CLOSED_PATHS.map { PathPatternRequestMatcher.withDefaults().matcher(it) },
    )

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        if (closed.matches(request)) {
            responseWriter.writeError(request, response, AppErrorType.FORBIDDEN)
            return
        }
        filterChain.doFilter(request, response)
    }

    companion object {
        const val AUTHORIZE_PATH = "/oauth2/authorize"
        val CLOSED_PATHS = setOf(
            "/oauth2/introspect",
            "/oauth2/revoke",
            "/oauth2/device_authorization",
            "/oauth2/device_verification",
        )
    }
}
