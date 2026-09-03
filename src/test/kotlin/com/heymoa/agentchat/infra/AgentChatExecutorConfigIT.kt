package com.heymoa.agentchat.infra

import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_SUBSCRIPTION_EXECUTOR
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskRejectedException
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 선언을 되읽는 거울이 아니다. 지키는 것은 「초과 연결이 큐에서 조용히 기다리면 안 된다」다 —
 * 기다리면 브라우저는 열린 줄 알고 아무것도 못 받는다. 즉시 거부돼야 503 으로 다시 붙을 수 있다.
 */
class AgentChatExecutorConfigIT(
    @Qualifier(AGENT_CHAT_SUBSCRIPTION_EXECUTOR) private val subscriptionExecutor: ThreadPoolTaskExecutor,
) : AbstractIntegrationTest() {
    @Test
    fun `구독 풀이 차면 큐에 안 쌓고 즉시 거부한다`() {
        val release = CountDownLatch(1)
        val started = CountDownLatch(AgentChatExecutorConfig.MAX_CONCURRENT_SUBSCRIPTIONS)
        try {
            repeat(AgentChatExecutorConfig.MAX_CONCURRENT_SUBSCRIPTIONS) {
                subscriptionExecutor.execute {
                    started.countDown()
                    release.await()
                }
            }
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue()

            assertThatThrownBy { subscriptionExecutor.execute { } }.isInstanceOf(TaskRejectedException::class.java)
        } finally {
            release.countDown()
        }
    }
}
