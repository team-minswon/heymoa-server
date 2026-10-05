package com.heymoa.agentdelegation.presentation.oauth

import com.heymoa.agentdelegation.application.AgentOAuthRegistrationLimitHandler
import com.heymoa.common.presentation.api.clientIpOf
import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.security.AppResponseWriter
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.web.filter.OncePerRequestFilter
import java.time.Clock

/**
 * 클라이언트 자체 등록(`POST /oauth2/register`) 앞에서 상한을 본다. 넘으면 429 와 `Retry-After` 를 낸다.
 *
 * **스프링 빈이 아니다.** [AgentOAuthSecurityConfig] 가 만든다.
 */
class AgentOAuthRegistrationLimitFilter(
    private val limitHandler: AgentOAuthRegistrationLimitHandler,
    private val responseWriter: AppResponseWriter,
    private val clock: Clock,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        if (request.method == "POST" && request.requestURI.removePrefix(request.contextPath) == REGISTER_PATH) {
            val retryAfter = limitHandler.tryAcquire(clientIpOf(request), clock.instant())
            if (retryAfter != null) {
                // MCP 상한과 같이 초 단위로 올린다
                response.setHeader(HttpHeaders.RETRY_AFTER, ((retryAfter.toMillis() + 999) / 1000).toString())
                responseWriter.writeError(response, AppErrorType.AGENT_REQUEST_RATE_LIMITED)
                return
            }
        }
        filterChain.doFilter(request, response)
    }

    companion object {
        const val REGISTER_PATH = "/oauth2/register"
    }
}
