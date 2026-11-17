package com.heymoa.agentchat.infra.ai

import com.heymoa.agentchat.application.AgentChatAiPort
import com.heymoa.agentchat.application.dto.AgentChatMessageApiRequest
import com.heymoa.agentchat.application.dto.ResumeApprovalApiRequest
import com.heymoa.agentchat.application.exception.AgentChatAiBusyException
import com.heymoa.agentchat.application.exception.AgentChatDispatchException
import com.heymoa.agentchat.application.exception.AgentChatUpstreamRejectedException
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.shared.infra.AnalysisProperties
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient

@Component
class AgentChatAiClient(restClientBuilder: RestClient.Builder, properties: AnalysisProperties) : AgentChatAiPort {
    private val restClient = restClientBuilder
        .baseUrl(properties.ai.baseUrl.toString())
        .requestFactory(requestFactory())
        .build()

    /** 차단기는 여기에 겁니다. [post] 에 걸면 같은 객체 안 호출이라 Spring 프록시를 안 거쳐 아무 일도 안 합니다. */
    @CircuitBreaker(name = CIRCUIT_BREAKER)
    override fun start(chatId: String, request: AgentChatMessageApiRequest): String? = post(
        restClient.post()
            .uri("/internal/v1/agent-chats/{chatId}/messages", chatId)
            .contentType(MediaType.APPLICATION_JSON)
            .body(request),
        notFoundIsRejection = false,
    )

    @CircuitBreaker(name = CIRCUIT_BREAKER)
    override fun resume(chatId: String, approvalId: String, request: ResumeApprovalApiRequest): String? = post(
        restClient.post()
            .uri("/internal/v1/agent-chats/{chatId}/approvals/{approvalId}/resolve", chatId, approvalId)
            .contentType(MediaType.APPLICATION_JSON)
            .body(request),
        notFoundIsRejection = true,
    )

    private fun post(spec: RestClient.RequestBodySpec, notFoundIsRejection: Boolean): String? {
        val (status, heartbeatToken) = try {
            requireNotNull(
                spec.exchange { _, response ->
                    if (response.isRefusedBeforeStart()) {
                        throw AgentChatAiBusyException(response.headers.retryAfterSeconds())
                    }
                    val token = if (response.statusCode.is2xxSuccessful) {
                        runCatching { response.bodyTo(AiAcceptance::class.java)?.supportedToken() }.getOrNull()
                    } else {
                        null
                    }
                    response.statusCode to token
                },
            )
        } catch (e: ResourceAccessException) {
            throw AgentChatDispatchException("heymoa-ai 에 닿지 못했습니다.", e, TurnFailureCode.UPSTREAM_ERROR)
        }
        when {
            status.is2xxSuccessful -> return heartbeatToken

            notFoundIsRejection && status.value() == HttpStatus.NOT_FOUND.value() ->
                throw AgentChatUpstreamRejectedException()

            status.is4xxClientError ->
                throw AgentChatDispatchException(
                    "heymoa-ai 가 거절했습니다: $status",
                    failureCode = TurnFailureCode.UPSTREAM_REJECTED,
                )

            else -> throw AgentChatDispatchException(
                "heymoa-ai 가 $status 를 반환했습니다.",
                failureCode = TurnFailureCode.UPSTREAM_ERROR,
            )
        }
    }

    /** 자리 없음이 503 이 아니라 429 인 것은 5xx 면 Service Connect 프록시가 멀쩡한 태스크를 30~300초 빼 버려서입니다. */
    private fun RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse.isRefusedBeforeStart(): Boolean {
        val expected = when (statusCode.value()) {
            HttpStatus.TOO_MANY_REQUESTS.value() -> CAPACITY
            HttpStatus.SERVICE_UNAVAILABLE.value() -> DRAINING
            else -> return false
        }
        return runCatching { bodyTo(AiError::class.java)?.code == expected }.getOrDefault(false)
    }

    private fun HttpHeaders.retryAfterSeconds() =
        getFirst(HttpHeaders.RETRY_AFTER)?.toIntOrNull() ?: DEFAULT_RETRY_AFTER_SECONDS

    private data class AiAcceptance(val heartbeatSupported: Boolean = false, val heartbeatToken: String? = null) {
        fun supportedToken(): String? = heartbeatToken?.takeIf { heartbeatSupported && UUID_TOKEN.matches(it) }
    }

    private data class AiError(val code: String? = null)

    /**
     * HTTP/1.1 전용인 [SimpleClientHttpRequestFactory] 가 필수입니다. heymoa-ai(uvicorn h11)는 HTTP/2 를 못 받는데, JDK
     * `HttpClient` 기본값은 평문 대상에 h2c 업그레이드를 시도하며 요청 본문을 빠뜨립니다.
     */
    private fun requestFactory(): ClientHttpRequestFactory = SimpleClientHttpRequestFactory().apply {
        setConnectTimeout(TIMEOUT_MS)
        setReadTimeout(TIMEOUT_MS)
    }

    companion object {
        const val CIRCUIT_BREAKER = "heymoa-ai-chat"

        private val UUID_TOKEN = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

        private const val TIMEOUT_MS = 5_000

        private const val CAPACITY = "CAPACITY"

        private const val DRAINING = "DRAINING"

        private const val DEFAULT_RETRY_AFTER_SECONDS = 10
    }
}
