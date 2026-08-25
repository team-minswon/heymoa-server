package com.heymoa.agentchat.infra

import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_SUBSCRIPTION_EXECUTOR
import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_TURN_EXECUTOR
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
 * **선언을 되읽는 거울이 아니다.** 여기서 지키는 것은 프로퍼티 값이 아니라
 * 「구독 거부가 곧 턴의 죽음이 되면 안 된다」와 「초과 요청이 큐에서 조용히 기다리면 안 된다」다.
 * 둘 다 설정만 봐서는 안 보이고, 어긋나면 **화면이 영원히 스피너를 돈다.**
 */
class AgentChatExecutorConfigIT(
    @Qualifier(AGENT_CHAT_TURN_EXECUTOR) private val turnExecutor: ThreadPoolTaskExecutor,
    @Qualifier(AGENT_CHAT_SUBSCRIPTION_EXECUTOR) private val subscriptionExecutor: ThreadPoolTaskExecutor,
) : AbstractIntegrationTest() {
    /** 한 풀이면 브라우저가 하나 더 붙는 것이 답을 만들던 실행을 밀어낸다. */
    @Test
    fun `턴 풀과 구독 풀은 다른 인스턴스다`() {
        assertThat(turnExecutor).isNotSameAs(subscriptionExecutor)
    }

    /**
     * 33번째가 큐에서 기다리면 **화면은 도는 것으로 그리는데 실제로는 아무것도 안 돈다.**
     * 즉시 거부돼야 호출부가 `FAILED(CAPACITY_EXCEEDED)`로 굳혀 알릴 수 있다.
     */
    @Test
    fun `턴 풀이 차면 큐에 안 쌓고 즉시 거부한다`() {
        val release = CountDownLatch(1)
        val started = CountDownLatch(AgentChatExecutorConfig.MAX_CONCURRENT_TURNS)
        try {
            repeat(AgentChatExecutorConfig.MAX_CONCURRENT_TURNS) {
                turnExecutor.execute {
                    started.countDown()
                    release.await()
                }
            }
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue()

            assertThatThrownBy { turnExecutor.execute { } }.isInstanceOf(TaskRejectedException::class.java)
        } finally {
            release.countDown()
        }
    }

    /** 구독이 턴보다 넉넉해야 한 턴에 탭 여럿이 붙는 것을 감당한다. */
    @Test
    fun `구독 풀이 턴 풀보다 크다`() {
        assertThat(subscriptionExecutor.maxPoolSize).isGreaterThan(turnExecutor.maxPoolSize)
    }
}
