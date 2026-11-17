package com.heymoa.agentchat.infra

import com.heymoa.common.infra.scheduling.MdcTaskDecorator
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.SimpleAsyncTaskExecutor

@Configuration
class AgentChatExecutorConfig {
    /** 상한을 넘으면 기다리지 않고 바로 거부해 503 으로 둡니다. 큐에서 기다리면 브라우저는 열린 줄 알고 아무것도 못 받습니다. */
    @Bean(AGENT_CHAT_SUBSCRIPTION_EXECUTOR, destroyMethod = "close")
    fun agentChatSubscriptionExecutor(
        @Value("\${agent-chat.turn-stream.max-subscriptions:$DEFAULT_MAX_SUBSCRIPTIONS}") maxSubscriptions: Int,
    ): SimpleAsyncTaskExecutor = SimpleAsyncTaskExecutor("agent-chat-sub-").apply {
        setVirtualThreads(true)
        concurrencyLimit = maxSubscriptions
        setRejectTasksWhenLimitReached(true)
        setTaskDecorator(MdcTaskDecorator())
    }

    companion object {
        const val AGENT_CHAT_SUBSCRIPTION_EXECUTOR = "agentChatSubscriptionExecutor"

        const val DEFAULT_MAX_SUBSCRIPTIONS = 512
    }
}
