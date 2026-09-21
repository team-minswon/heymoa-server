package com.heymoa.agentchat.infra.ai

import com.heymoa.agentchat.application.exception.AgentChatStreamException
import io.github.resilience4j.common.circuitbreaker.configuration.CircuitBreakerConfigCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * 에이전트 채팅 회로가 **무엇을 실패로 셀지**를 술어로 정합니다.
 *
 * 다른 상대는 `application.yml` 의 `record-exceptions` 로 끝납니다 — 예외 **타입**이 곧 판정이기
 * 때문입니다. 여기만 그게 안 됩니다. [AgentChatAiClient] 는 `exchange` 로 상태 코드만 읽고
 * **자기 예외로 번역해서 던지므로**, 5xx 든 4xx 든 밖으로 나오는 타입이
 * [AgentChatStreamException] 하나입니다. 타입 목록으로 걸면 둘이 같이 걸리거나 같이 빠집니다.
 *
 * 가르는 값은 이미 있습니다. `TurnFailureCode.retryable` 이 **「다시 눌러 볼 만한가」**를 담고
 * 있고, 그것이 곧 「상대가 아픈가」입니다 — 5xx 와 연결 실패는 `true`, 4xx 거절은 `false`.
 * 차단기가 필요한 판정과 화면이 「다시 시도」를 그리는 판정이 같은 값에서 나옵니다.
 *
 * ⚠️ **이 자리에서 429 는 회로를 안 엽니다.** [AgentChatAiClient] 가 4xx 를 전부
 * `UPSTREAM_REJECTED` 로 묶기 때문입니다. 지금 heymoa-ai 는 한도를 걸지 않아 해당이 없지만,
 * 거는 날에는 그 번역을 먼저 갈라야 합니다.
 */
@Configuration
class AgentChatCircuitBreakerConfig {
    @Bean
    fun agentChatCircuitBreakerCustomizer(): CircuitBreakerConfigCustomizer =
        CircuitBreakerConfigCustomizer.of(AgentChatAiClient.CIRCUIT_BREAKER) { builder ->
            builder.recordException { it is AgentChatStreamException && it.failureCode.retryable }
        }
}
