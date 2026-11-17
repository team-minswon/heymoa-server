package com.heymoa.agentchat.infra.ai

import com.heymoa.agentchat.application.exception.AgentChatAiBusyException
import com.heymoa.agentchat.application.exception.AgentChatDispatchException
import io.github.resilience4j.common.circuitbreaker.configuration.CircuitBreakerConfigCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class AgentChatCircuitBreakerConfig {
    @Bean
    fun agentChatCircuitBreakerCustomizer(): CircuitBreakerConfigCustomizer =
        CircuitBreakerConfigCustomizer.of(AgentChatAiClient.CIRCUIT_BREAKER) { builder ->
            builder.recordException { it is AgentChatDispatchException && it.failureCode.retryable }
                .ignoreExceptions(AgentChatAiBusyException::class.java)
        }
}
