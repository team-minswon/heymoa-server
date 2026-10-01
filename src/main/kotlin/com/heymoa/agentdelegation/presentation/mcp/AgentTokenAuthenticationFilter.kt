package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.AgentDelegationUsageHandler
import com.heymoa.agentdelegation.application.ResolveAgentDelegationHandler
import com.heymoa.agentdelegation.application.dto.ActiveAgentDelegation
import com.heymoa.agentdelegation.domain.AgentDelegationUsageOutcome
import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.security.AppResponseWriter
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.web.filter.OncePerRequestFilter
import java.time.Clock
import java.time.Duration

/**
 * 외부 에이전트의 `Authorization: Bearer <개인 토큰>` 을 위임으로 바꾸고, 요청 상한을 보고, 끝에 사용 내역을 남긴다.
 *
 * 거절은 둘이다. 토큰이 없거나 틀리거나 회수·만료됐거나 맡긴 사람이 더는 멤버가 아니면 **모두 같은 401** —
 * 차이를 응답에 실으면 남의 토큰이 살아 있는지 떠볼 수 있다. 상한을 넘으면 429 와 `Retry-After`.
 *
 * **스프링 빈이 아니다.** Boot 는 빈으로 등록된 Filter 를 모든 요청의 서블릿 필터로도 등록한다 —
 * [com.heymoa.common.presentation.api.security.InternalTokenAuthenticationFilter] 와 같은 이유로
 * [McpSecurityConfig] 가 `/mcp` 체인에서만 직접 만들어 끼운다.
 */
class AgentTokenAuthenticationFilter(
    private val resolveHandler: ResolveAgentDelegationHandler,
    private val usageHandler: AgentDelegationUsageHandler,
    private val responseWriter: AppResponseWriter,
    private val clock: Clock,
) : OncePerRequestFilter() {
    private val log = LoggerFactory.getLogger(javaClass)
    private val securityContextRepository = RequestAttributeSecurityContextRepository()

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val now = clock.instant()
        val delegation = bearerToken(request)?.let { resolveHandler.resolve(it, now) }
        if (delegation == null) {
            // 정상 흐름이라 DEBUG — 쿠키 인증의 401 과 같은 판단(RestAuthenticationEntryPoint)
            log.debug("외부 에이전트 인증 거절: uri={}", request.requestURI)
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
            responseWriter.writeError(response, AppErrorType.UNAUTHORIZED)
            return
        }
        val retryAfter = usageHandler.retryAfter(delegation.delegationId, now)
        if (retryAfter != null) {
            log.warn(
                "외부 에이전트 요청 상한 초과: delegationId={}, retryAfterSeconds={}",
                delegation.delegationId,
                ceilSeconds(retryAfter),
            )
            response.setHeader(HttpHeaders.RETRY_AFTER, ceilSeconds(retryAfter).toString())
            responseWriter.writeError(response, AppErrorType.AGENT_REQUEST_RATE_LIMITED)
            return
        }

        authenticate(request, response, delegation)
        val usage = McpRequestUsage()
        request.setAttribute(McpRequestUsage.ACTIVE_DELEGATION_ATTRIBUTE, delegation)
        request.setAttribute(McpRequestUsage.ATTRIBUTE, usage)
        val startedAt = System.nanoTime()
        try {
            filterChain.doFilter(request, response)
        } finally {
            val failed = usage.toolFailed || response.status >= 400
            usageHandler.record(
                delegationId = delegation.delegationId,
                toolName = usage.toolName,
                outcome = if (failed) AgentDelegationUsageOutcome.FAILED else AgentDelegationUsageOutcome.SUCCEEDED,
                resultCount = usage.resultCount,
                durationMs = Duration.ofNanos(System.nanoTime() - startedAt).toMillis(),
                occurredAt = now,
            )
        }
    }

    private fun authenticate(
        request: HttpServletRequest,
        response: HttpServletResponse,
        delegation: ActiveAgentDelegation,
    ) {
        val context = SecurityContextHolder.createEmptyContext()
        context.authentication = UsernamePasswordAuthenticationToken(delegation, null, emptyList())
        SecurityContextHolder.setContext(context)
        securityContextRepository.saveContext(context, request, response)
    }

    private fun bearerToken(request: HttpServletRequest): String? = request.getHeader(HttpHeaders.AUTHORIZATION)
        ?.takeIf { it.startsWith(BEARER_PREFIX, ignoreCase = true) }
        ?.substring(BEARER_PREFIX.length)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    private fun ceilSeconds(duration: Duration): Long = (duration.toMillis() + 999) / 1000

    companion object {
        private const val BEARER_PREFIX = "Bearer "
    }
}
