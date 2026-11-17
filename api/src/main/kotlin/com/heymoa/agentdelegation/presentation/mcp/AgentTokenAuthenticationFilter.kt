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
import org.springframework.dao.DataAccessException
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.transaction.TransactionException
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.util.ContentCachingResponseWrapper
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant

/** 스프링 빈이 아닙니다. Boot 는 빈 Filter 를 모든 요청의 서블릿 필터로도 등록해서 [McpSecurityConfig] 가 `/mcp` 체인에만 끼웁니다. */
class AgentTokenAuthenticationFilter(
    private val resolveHandler: ResolveAgentDelegationHandler,
    private val usageHandler: AgentDelegationUsageHandler,
    private val responseWriter: AppResponseWriter,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
    private val resourceMetadataUrl: String? = null,
) : OncePerRequestFilter() {
    private val log = LoggerFactory.getLogger(javaClass)
    private val securityContextRepository = RequestAttributeSecurityContextRepository()

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        if (request.getHeader(HttpHeaders.ORIGIN) != null) {
            log.debug("외부 에이전트 요청 거절: uri={}, reason=browser_origin", request.requestURI)
            responseWriter.writeError(request, response, AppErrorType.FORBIDDEN)
            return
        }
        val now = clock.instant()
        val delegation = try {
            admit(request, response, now)
        } catch (e: DataAccessException) {
            rejectUnavailable(request, response, e)
            null
        } catch (e: TransactionException) {
            rejectUnavailable(request, response, e)
            null
        } ?: return
        authenticate(request, response, delegation)
        val usage = McpRequestUsage()
        request.setAttribute(McpRequestUsage.ACTIVE_DELEGATION_ATTRIBUTE, delegation)
        request.setAttribute(McpRequestUsage.ATTRIBUTE, usage)
        // MCP 는 없는 메서드·없는 도구를 HTTP 200 에 JSON-RPC 오류로 답해서 본문도 봅니다
        val cached = ContentCachingResponseWrapper(response)
        val startedAt = System.nanoTime()
        var completed = false
        try {
            filterChain.doFilter(request, cached)
            completed = true
        } finally {
            val failed = !completed || usage.toolFailed || cached.status >= 400 || hasJsonRpcError(cached)
            try {
                usageHandler.record(
                    delegationId = delegation.delegationId,
                    toolName = usage.toolName,
                    outcome = if (failed) AgentDelegationUsageOutcome.FAILED else AgentDelegationUsageOutcome.SUCCEEDED,
                    resultCount = usage.resultCount,
                    durationMs = Duration.ofNanos(System.nanoTime() - startedAt).toMillis(),
                    occurredAt = now,
                )
            } catch (e: RuntimeException) {
                log.error("외부 에이전트 사용 내역 기록 실패: delegationId={}", delegation.delegationId, e)
            }
            cached.copyBodyToResponse()
        }
    }

    private fun admit(
        request: HttpServletRequest,
        response: HttpServletResponse,
        now: Instant,
    ): ActiveAgentDelegation? {
        val delegation = bearerToken(request)?.let { resolveHandler.resolve(it, now) }
        if (delegation == null) {
            rejectUnauthorized(request, response)
            return null
        }
        val retryAfter = usageHandler.retryAfter(delegation.delegationId, now)
        if (retryAfter != null) {
            log.warn(
                "외부 에이전트 요청 거절: delegationId={}, reason=rate_limited, retryAfterSeconds={}",
                delegation.delegationId,
                ceilSeconds(retryAfter),
            )
            response.setHeader(HttpHeaders.RETRY_AFTER, ceilSeconds(retryAfter).toString())
            responseWriter.writeError(request, response, AppErrorType.AGENT_REQUEST_RATE_LIMITED)
            return null
        }
        if (!resolveHandler.markUsed(delegation.delegationId, now)) {
            rejectUnauthorized(request, response)
            return null
        }
        return delegation
    }

    private fun rejectUnavailable(request: HttpServletRequest, response: HttpServletResponse, e: RuntimeException) {
        log.warn("외부 에이전트 요청 거절: uri={}, reason=unavailable, exception={}", request.requestURI, e.javaClass.simpleName)
        responseWriter.writeError(request, response, AppErrorType.SERVICE_UNAVAILABLE)
    }

    private fun rejectUnauthorized(request: HttpServletRequest, response: HttpServletResponse) {
        log.debug("외부 에이전트 요청 거절: uri={}, reason=unauthorized", request.requestURI)
        response.setHeader(
            HttpHeaders.WWW_AUTHENTICATE,
            resourceMetadataUrl?.let { "Bearer resource_metadata=\"$it\"" } ?: "Bearer",
        )
        responseWriter.writeError(request, response, AppErrorType.UNAUTHORIZED)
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

    private fun hasJsonRpcError(response: ContentCachingResponseWrapper): Boolean {
        if (response.contentType?.startsWith(MediaType.APPLICATION_JSON_VALUE) != true) return false
        val body = response.contentAsByteArray
        if (body.isEmpty()) return false
        val node = runCatching { objectMapper.readTree(body) }.getOrNull() ?: return false
        // Jackson 3 의 `JsonNode.map`·`any` 류는 원소가 아니라 노드에 붙는 것이 있어 `toList()` 로 원소를 돕니다
        return if (node.isArray) node.toList().any { it.has("error") } else node.has("error")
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
