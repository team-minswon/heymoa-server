package com.heymoa.agentchat.infra

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

/**
 * agent 채팅 SSE 중계 전용 executor. 일반 applicationTaskExecutor·STOMP 스케줄러(heartbeat)와 분리해,
 * 오래 열리는 스트림이 공용 스레드를 점유하지 않게 한다.
 */
@Configuration
class AgentChatExecutorConfig {
    @Bean(AGENT_CHAT_SSE_EXECUTOR, destroyMethod = "shutdown")
    fun agentChatSseExecutor(): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        corePoolSize = 4
        maxPoolSize = 32
        queueCapacity = 128
        setThreadNamePrefix("agent-chat-sse-")
        initialize()
    }

    companion object {
        const val AGENT_CHAT_SSE_EXECUTOR = "agentChatSseExecutor"
    }
}
