package com.heymoa.agentchat.infra.ai

import com.heymoa.agentchat.application.exception.AgentChatAiBusyException
import com.heymoa.agentchat.application.exception.AgentChatDispatchException
import io.github.resilience4j.common.circuitbreaker.configuration.CircuitBreakerConfigCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * 에이전트 채팅 회로가 무엇을 실패로 셀지를 술어로 정합니다.
 *
 * 다른 상대는 `application.yml` 의 `record-exceptions` 로 끝납니다 — 예외 타입이 곧 판정이기
 * 때문입니다. 여기만 그게 안 됩니다. [AgentChatAiClient] 는 `exchange` 로 상태 코드만 읽고
 * 자기 예외로 번역해서 던지므로, 5xx 든 4xx 든 밖으로 나오는 타입이
 * [AgentChatDispatchException] 하나입니다. 타입 목록으로 걸면 둘이 같이 걸리거나 같이 빠집니다.
 *
 * 가르는 값은 이미 있습니다. `TurnFailureCode.retryable` 이 「다시 눌러 볼 만한가」를 담고
 * 있고, 그것이 곧 「상대가 아픈가」입니다 — 5xx 와 연결 실패는 `true`, 4xx 거절은 `false`.
 * 차단기가 필요한 판정과 화면이 「다시 시도」를 그리는 판정이 같은 값에서 나옵니다.
 *
 * 이 자리에서 429 는 회로를 안 엽니다. [AgentChatAiClient] 가 4xx 를 전부
 * `UPSTREAM_REJECTED` 로 묶기 때문입니다.
 *
 * heymoa-ai 의 자리 없음(429 `CAPACITY`)은 클라이언트가 [AgentChatAiBusyException] 으로 따로 번역하고
 * 여기서 무시합니다. 실패로 세면 몰릴 때마다 회로가 열려 30초 동안 전원이 실패합니다.
 */
@Configuration
class AgentChatCircuitBreakerConfig {
    @Bean
    fun agentChatCircuitBreakerCustomizer(): CircuitBreakerConfigCustomizer =
        CircuitBreakerConfigCustomizer.of(AgentChatAiClient.CIRCUIT_BREAKER) { builder ->
            builder.recordException { it is AgentChatDispatchException && it.failureCode.retryable }
                // 자리 없음은 아픈 것도 성한 것도 아니다. 성공으로 세면 몰릴 때 실패율이 묽어진다.
                .ignoreExceptions(AgentChatAiBusyException::class.java)
        }
}
