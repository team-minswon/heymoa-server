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

/**
 * heymoa-ai 에 턴 시작·승인 재개를 넘긴다. `202` 만 본다 — 프레임은 응답이 아니라 Valkey Stream 으로 온다.
 * heymoa-ai 는 analysis 와 같은 서비스라 base-url 은 [AnalysisProperties.ai] 를 공유한다.
 */
@Component
class AgentChatAiClient(restClientBuilder: RestClient.Builder, properties: AnalysisProperties) : AgentChatAiPort {
    private val restClient = restClientBuilder
        .baseUrl(properties.ai.baseUrl.toString())
        .requestFactory(requestFactory())
        .build()

    /**
     * 차단기를 여기에 겁니다. [post] 에 걸면 같은 객체 안의 호출이라 프록시를 안 거쳐
     * 조용히 아무 일도 안 합니다.
     */
    @CircuitBreaker(name = CIRCUIT_BREAKER)
    override fun start(chatId: String, request: AgentChatMessageApiRequest): String? = post(
        restClient.post()
            .uri("/internal/v1/agent-chats/{chatId}/messages", chatId)
            .contentType(MediaType.APPLICATION_JSON)
            .body(request),
        notFoundIsRejection = false,
    )

    /** `404` 는 「멈춰 선 자리가 이 승인이 아니다」다. 호출부가 claim 을 되돌린다. */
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
                        // 구 AI의 빈 202와 지원 없는 응답은 기존 300초 경로로 돌아갑니다.
                        runCatching { response.bodyTo(AiAcceptance::class.java)?.supportedToken() }.getOrNull()
                    } else {
                        null
                    }
                    response.statusCode to token
                },
            )
        } catch (e: ResourceAccessException) {
            // 연결 거부·DNS 실패·타임아웃. 일시적인 upstream 장애라 재시도 가능으로 굳힌다.
            throw AgentChatDispatchException("heymoa-ai 에 닿지 못했습니다.", e, TurnFailureCode.UPSTREAM_ERROR)
        }
        when {
            status.is2xxSuccessful -> return heartbeatToken

            notFoundIsRejection && status.value() == HttpStatus.NOT_FOUND.value() ->
                throw AgentChatUpstreamRejectedException()

            // 같은 요청은 또 거절된다 — 화면이 「다시 시도」를 안 그린다.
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

    /**
     * ai 가 턴을 시작하기 전에 거절한 둘이다 — 자리가 찼다(429 `CAPACITY`), 내려가는 중이다(503 `DRAINING`).
     * 둘 다 다른 태스크에 같은 `turnId` 로 다시 보낼 수 있다.
     *
     * 자리 없음이 429 인 것은 5xx 면 Service Connect 프록시가 30초에 다섯 번 만에 멀쩡한 태스크를 30~300초
     * 빼 버려서다. 내려가는 태스크는 빠지는 게 맞으니 503 그대로다.
     */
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
     * [SimpleClientHttpRequestFactory] 가 HTTP/1.1 전용이라는 점이 여기서는 필수 조건이다.
     * heymoa-ai 는 uvicorn(h11)이라 HTTP/2 를 못 받는데, JDK `HttpClient` 의 기본값은 HTTP/2 여서 평문 대상에
     * h2c 업그레이드를 시도하며 요청 본문을 빠뜨린다. 되돌리면 [AgentChatAiClientIT] 가 깨진다.
     */
    private fun requestFactory(): ClientHttpRequestFactory = SimpleClientHttpRequestFactory().apply {
        setConnectTimeout(TIMEOUT_MS)
        // 스키마 검증과 태스크 등록뿐이라 짧다. 프레임을 기다리는 자리가 아니다.
        setReadTimeout(TIMEOUT_MS)
    }

    companion object {
        /**
         * 분석 디스패치와 같은 호스트인데 회로를 가릅니다. 합치면 배경 작업이 느려져 열린
         * 회로가 사용자가 기다리는 채팅까지 끊습니다 — 해가 비대칭입니다.
         */
        const val CIRCUIT_BREAKER = "heymoa-ai-chat"

        private val UUID_TOKEN = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

        private const val TIMEOUT_MS = 5_000

        private const val CAPACITY = "CAPACITY"

        private const val DRAINING = "DRAINING"

        private const val DEFAULT_RETRY_AFTER_SECONDS = 10
    }
}
