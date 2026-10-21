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
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.util.ContentCachingResponseWrapper
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration

/**
 * 외부 에이전트의 `Authorization: Bearer <개인 토큰>` 을 위임으로 바꾸고, 요청 상한을 보고, 끝에 사용 내역을 남긴다.
 *
 * 거절은 셋이다. 브라우저 `Origin` 이 실리면 토큰을 보기 전에 403 — 에이전트는 Origin 을 싣지 않으니 웹 페이지가
 * 사용자 몰래 보낸 요청이다(표준이 요구하는 DNS 리바인딩 방어). 토큰이 없거나 틀리거나 회수·만료됐거나 맡긴 사람이
 * 더는 멤버가 아니면 **모두 같은 401** — 차이를 응답에 실으면 남의 토큰이 살아 있는지 떠볼 수 있다. 상한을 넘으면
 * 429 와 `Retry-After`. 셋 다 사용으로 세지 않고 상한에도 들지 않는다.
 *
 * OAuth 가 켜져 있으면([resourceMetadataUrl]) 401 의 `WWW-Authenticate` 가 보호 리소스 메타데이터 위치를 알린다(RFC 9728,
 * APP-885). 에이전트는 그 주소에서 인가 서버를 찾는다. 꺼져 있으면 지금처럼 `Bearer` 만이다.
 *
 * **스프링 빈이 아니다.** Boot 는 빈으로 등록된 Filter 를 모든 요청의 서블릿 필터로도 등록한다 —
 * [com.heymoa.common.presentation.api.security.InternalTokenAuthenticationFilter] 와 같은 이유로
 * [McpSecurityConfig] 가 `/mcp` 체인에서만 직접 만들어 끼운다.
 */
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
        val delegation = bearerToken(request)?.let { resolveHandler.resolve(it, now) }
        if (delegation == null) {
            rejectUnauthorized(request, response)
            return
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
            return
        }

        // 상한을 통과한 요청만 사용으로 센다 — 429 만 받는 에이전트가 유휴 만료를 미루지 못하게.
        // 판정 뒤에 회수됐으면 잠근 채 다시 본 여기서 같은 401 로 끝난다
        if (!resolveHandler.markUsed(delegation.delegationId, now)) {
            rejectUnauthorized(request, response)
            return
        }
        authenticate(request, response, delegation)
        val usage = McpRequestUsage()
        request.setAttribute(McpRequestUsage.ACTIVE_DELEGATION_ATTRIBUTE, delegation)
        request.setAttribute(McpRequestUsage.ATTRIBUTE, usage)
        // MCP 는 없는 메서드·없는 도구를 HTTP 200 에 JSON-RPC 오류로 답한다 — 상태 코드만 보면 성공으로 남아서 본문도 본다
        val cached = ContentCachingResponseWrapper(response)
        val startedAt = System.nanoTime()
        try {
            filterChain.doFilter(request, cached)
        } finally {
            val failed = usage.toolFailed || cached.status >= 400 || hasJsonRpcError(cached)
            // 기록을 먼저 남기고 응답을 보낸다. 응답을 먼저 보내면 클라이언트가 그것을 받고 보낸 다음 요청이 이 기록보다
            // 먼저 상한을 세어 상한이 한 박자 늦는다.
            // 기록이 실패해도 도구 결과는 그대로 보낸다 — 예외를 올리면 이미 끝난 읽기가 기록 장애 때문에 오류로 바뀐다.
            // 그 요청은 상한에 안 든다(기록이 안 되는 동안은 상한이 느슨해진다)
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

    private fun rejectUnauthorized(request: HttpServletRequest, response: HttpServletResponse) {
        // 정상 흐름이라 DEBUG — 쿠키 인증의 401 과 같은 판단(RestAuthenticationEntryPoint)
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

    /**
     * ponytail: 응답을 한 번 더 읽는다. 도구 결과가 커지면 그만큼 비싸진다 — 그때는 SDK 의 요청 처리기를 감싸
     * JSON-RPC 응답 객체를 직접 본다.
     */
    private fun hasJsonRpcError(response: ContentCachingResponseWrapper): Boolean {
        if (response.contentType?.startsWith(MediaType.APPLICATION_JSON_VALUE) != true) return false
        val body = response.contentAsByteArray
        if (body.isEmpty()) return false
        val node = runCatching { objectMapper.readTree(body) }.getOrNull() ?: return false
        // Jackson 3 의 `JsonNode.map`·`any` 류는 원소가 아니라 노드에 붙는 것이 있어 `toList()` 로 원소를 돈다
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
