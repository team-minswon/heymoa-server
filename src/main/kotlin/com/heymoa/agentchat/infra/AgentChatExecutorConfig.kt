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
        // SSE 스트림은 수명 내내 스레드를 점유하므로 큐잉이 곧 굶주림이다.
        // core=max로 즉시 확장하고 queue=0(SynchronousQueue)으로 초과 요청은 즉시 거부한다.
        corePoolSize = MAX_CONCURRENT_STREAMS
        maxPoolSize = MAX_CONCURRENT_STREAMS
        queueCapacity = 0
        setAllowCoreThreadTimeOut(true) // 유휴 스레드는 keepAlive 후 회수
        keepAliveSeconds = 60
        setThreadNamePrefix("agent-chat-sse-")
        initialize()
    }

    companion object {
        const val AGENT_CHAT_SSE_EXECUTOR = "agentChatSseExecutor"
        private const val MAX_CONCURRENT_STREAMS = 32
    }
}
