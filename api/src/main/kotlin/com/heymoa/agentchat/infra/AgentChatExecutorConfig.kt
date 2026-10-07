package com.heymoa.agentchat.infra

import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.core.task.TaskDecorator

/**
 * 구독 전용 executor. 일반 `applicationTaskExecutor`·STOMP 스케줄러와 분리해, 오래 도는 스트림이 공용
 * 스레드를 점유하지 않게 한다. 턴 실행 풀은 없다 — server 는 ai 연결을 안 쥔다.
 */
@Configuration
class AgentChatExecutorConfig {
    /**
     * 구독 하나가 가상 스레드 하나다. 펌프는 200ms 마다 자는 루프라 플랫폼 스레드를 쥐면 상한이 스레드 수가
     * 된다 — 몰림 시험에서 64 에 막혀 `202` 를 받은 턴의 구독이 503 이었다.
     *
     * 상한을 넘으면 기다리지 않고 즉시 거부되고 503 이 된다 — 큐에서 기다리면 브라우저는 열린 줄 알고
     * 아무것도 못 받는다. 거부돼도 턴은 계속 돈다. 구독 하나가 드는 것은 Valkey 폴링 초당 5번과 하트비트마다
     * 턴 행 조회 하나다.
     */
    @Bean(AGENT_CHAT_SUBSCRIPTION_EXECUTOR, destroyMethod = "close")
    fun agentChatSubscriptionExecutor(
        @Value("\${agent-chat.turn-stream.max-subscriptions:$DEFAULT_MAX_SUBSCRIPTIONS}") maxSubscriptions: Int,
    ): SimpleAsyncTaskExecutor = SimpleAsyncTaskExecutor("agent-chat-sub-").apply {
        setVirtualThreads(true)
        concurrencyLimit = maxSubscriptions
        setRejectTasksWhenLimitReached(true)
        setTaskDecorator(mdcPropagating())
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

        /** 동시에 붙어 있는 연결. 여기서 거부되면 503이고 턴은 계속 돈다. 몰림 시험이 잰 값은 docs 몰림 절에 있다. */
        const val DEFAULT_MAX_SUBSCRIPTIONS = 512
    }
}
