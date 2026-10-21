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
 * 아직 열지 않는 인가 서버 엔드포인트를 막는다.
 *
 * - 동의 제출(`POST /oauth2/authorize`)은 열지 않는다. 그 길로는 워크스페이스 없이 인가 코드가 나간다 — 동의는 쿠키 체인의
 *   동의 API 가 위임과 묶어 받는다(APP-886). 동의 제출은 SAS 인가 엔드포인트 필터가 권한 검사보다 먼저 처리해서
 *   `authorizeHttpRequests` 로는 막히지 않는다 — 그래서 그 필터 앞에서 막는다
 * - 토큰 조회·철회·device 엔드포인트는 MCP 클라이언트 흐름에 쓰이지 않는다. 끊기는 위임 회수로 한다
 *
 * 경로는 SAS 와 같은 [PathPatternRequestMatcher] 로 본다. `requestURI` 를 문자열로 비교하면 `/oauth2/%61uthorize` 처럼
 * 인코딩한 경로가 이 필터를 지나 SAS 에는 같은 엔드포인트로 닿는다.
 *
 * **스프링 빈이 아니다.** [AgentOAuthSecurityConfig] 가 만든다.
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
