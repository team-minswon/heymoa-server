package com.heymoa.agentchat.infra

import org.slf4j.MDC
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.TaskDecorator
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

/**
 * 구독 전용 executor. 일반 `applicationTaskExecutor`·STOMP 스케줄러와 분리해, 오래 도는 스트림이 공용
 * 스레드를 점유하지 않게 한다. 턴 실행 풀은 없다 — server 는 ai 연결을 안 쥔다.
 */
@Configuration
class AgentChatExecutorConfig {
    /**
     * **붙어 있는 연결**을 센다. `queue=0` 이라 65번째는 기다리지 않고 즉시 거부되고 503 이 된다 — 큐에서
     * 기다리면 브라우저는 열린 줄 알고 아무것도 못 받는다. 거부돼도 턴은 계속 돈다.
     *
     * 64는 안 잰 값이다. 「사람당 탭 몇 개」를 재고 다시 정해야 한다.
     */
    @Bean(AGENT_CHAT_SUBSCRIPTION_EXECUTOR, destroyMethod = "shutdown")
    fun agentChatSubscriptionExecutor(): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        corePoolSize = MAX_CONCURRENT_SUBSCRIPTIONS
        maxPoolSize = MAX_CONCURRENT_SUBSCRIPTIONS
        queueCapacity = 0
        setAllowCoreThreadTimeOut(true)
        keepAliveSeconds = 60
        setThreadNamePrefix("agent-chat-sub-")
        setTaskDecorator(mdcPropagating())
        initialize()
    }

    /**
     * 제출 시점의 MDC를 작업 스레드에 복사하고 끝나면 되돌립니다. 되돌리는 것이 지우는 것보다 중요합니다 —
     * 풀 스레드는 재사용되므로, 그냥 clear 하면 그 스레드가 원래 들고 있던 맥락까지 날아갑니다.
     */
    private fun mdcPropagating() = TaskDecorator { runnable ->
        val submitted = MDC.getCopyOfContextMap()
        Runnable {
            val previous = MDC.getCopyOfContextMap()
            if (submitted != null) MDC.setContextMap(submitted) else MDC.clear()
            try {
                runnable.run()
            } finally {
                if (previous != null) MDC.setContextMap(previous) else MDC.clear()
            }
        }
    }

    companion object {
        const val AGENT_CHAT_SUBSCRIPTION_EXECUTOR = "agentChatSubscriptionExecutor"

        /** 동시에 **붙어 있는 연결**. 여기서 거부되면 503이고 턴은 계속 돈다. */
        const val MAX_CONCURRENT_SUBSCRIPTIONS = 64
    }
}
