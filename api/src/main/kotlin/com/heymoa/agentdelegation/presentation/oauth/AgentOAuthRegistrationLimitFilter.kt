package com.heymoa.agentdelegation.presentation.oauth

import com.heymoa.agentdelegation.application.AgentOAuthRegistrationLimitHandler
import com.heymoa.common.presentation.api.clientIpOf
import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.security.AppResponseWriter
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
import org.springframework.web.filter.OncePerRequestFilter
import java.time.Clock

/** 경로는 SAS 와 같은 매처로 봅니다. 문자열 비교면 `/oauth2/%72egister` 가 상한을 지나칩니다. 스프링 빈이 아닙니다. */
class AgentOAuthRegistrationLimitFilter(
    private val limitHandler: AgentOAuthRegistrationLimitHandler,
    private val responseWriter: AppResponseWriter,
    private val clock: Clock,
) : OncePerRequestFilter() {
    private val register = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, REGISTER_PATH)

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        if (register.matches(request)) {
            val retryAfter = limitHandler.tryAcquire(clientIpOf(request), clock.instant())
            if (retryAfter != null) {
                response.setHeader(HttpHeaders.RETRY_AFTER, ((retryAfter.toMillis() + 999) / 1000).toString())
                responseWriter.writeError(request, response, AppErrorType.AGENT_REQUEST_RATE_LIMITED)
                return
            }
        }
        filterChain.doFilter(request, response)
    }

    companion object {
        const val REGISTER_PATH = "/oauth2/register"
    }
}
