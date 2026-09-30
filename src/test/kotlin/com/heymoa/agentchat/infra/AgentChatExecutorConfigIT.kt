package com.heymoa.agentchat.infra

import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_SUBSCRIPTION_EXECUTOR
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.core.task.TaskRejectedException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 선언을 되읽는 거울이 아니다. 지키는 것은 둘이다.
 *
 * 「초과 연결이 큐에서 조용히 기다리면 안 된다」 — 기다리면 브라우저는 열린 줄 알고 아무것도 못 받는다.
 * 즉시 거부돼야 503 으로 다시 붙을 수 있다.
 *
 * 「구독 하나가 플랫폼 스레드 하나를 쥐지 않는다」 — 펌프는 200ms 마다 자는 루프라 스레드를 쥐면 상한이
 * 스레드 수가 된다. 몰림 시험에서 64 에 막혔다.
 */
class AgentChatExecutorConfigIT(
    @Qualifier(AGENT_CHAT_SUBSCRIPTION_EXECUTOR) private val subscriptionExecutor: SimpleAsyncTaskExecutor,
) : AbstractIntegrationTest() {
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
