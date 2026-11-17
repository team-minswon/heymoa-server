package com.heymoa.agentchat.infra

import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.DEFAULT_MAX_SUBSCRIPTIONS
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.core.task.TaskRejectedException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AgentChatExecutorConfigTest {
    private val subscriptionExecutor = AgentChatExecutorConfig().agentChatSubscriptionExecutor(
        DEFAULT_MAX_SUBSCRIPTIONS,
    )

    @AfterEach
    fun tearDown() = subscriptionExecutor.close()

    @Test
    fun `구독 상한이 차면 큐에 안 쌓고 즉시 거부한다`() {
        val release = CountDownLatch(1)
        val cap = subscriptionExecutor.concurrencyLimit
        val started = CountDownLatch(cap)
        try {
            repeat(cap) {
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

    @Test
    fun `구독은 가상 스레드에서 돈다`() {
        val virtual = CompletableFuture<Boolean>()

        subscriptionExecutor.execute { virtual.complete(Thread.currentThread().isVirtual) }

        assertThat(virtual.get(5, TimeUnit.SECONDS)).isTrue()
    }

    @Test
    fun `상한은 몰림 시험 전의 64 보다 크다`() {
        assertThat(subscriptionExecutor.concurrencyLimit).isGreaterThan(64)
    }
}
