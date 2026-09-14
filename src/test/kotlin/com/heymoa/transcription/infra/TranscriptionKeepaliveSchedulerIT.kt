package com.heymoa.transcription.infra

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.infra.TranscriptionKeepaliveSchedulerConfig.Companion.KEEPALIVE_SCHEDULER
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * **풀 이름을 되읽지 않는다.** 그건 거울이라, 선언을 고치면 검사도 같이 고치게 돼 회귀를 못
 * 잡는다. 지키려는 것은 이름이 아니라 **굶지 않는 것**이다.
 *
 * 배선이 틀리면(`scheduler` 이름 오타) 컨텍스트가 아예 안 뜨므로 그건 다른 검사가 이미 잡는다.
 * 여기서 잡는 것은 **같은 풀을 쓰게 되는 것** — 그때는 오류 없이 조용히 늦어진다.
 */
class TranscriptionKeepaliveSchedulerIT(
    @Qualifier("taskScheduler") private val shared: ThreadPoolTaskScheduler,
    @Qualifier(KEEPALIVE_SCHEDULER) private val keepalive: ThreadPoolTaskScheduler,
) : AbstractIntegrationTest() {
    @Test
    fun `공용 풀이 꽉 차 있어도 keepalive 는 바로 돈다`() {
        val release = CountDownLatch(1)
        val occupied = CountDownLatch(shared.poolSize)
        // 조립과 결과 재조회가 같은 주기라 같이 길어지는 상황이다
        repeat(shared.poolSize) {
            shared.execute {
                occupied.countDown()
                release.await()
            }
        }
        assertThat(occupied.await(5, TimeUnit.SECONDS)).isTrue()

        val ran = CountDownLatch(1)
        try {
            keepalive.execute { ran.countDown() }

            // 같은 풀이면 위 작업들 뒤에 서서 이 기다림을 못 넘긴다
            assertThat(ran.await(1, TimeUnit.SECONDS)).isTrue()
        } finally {
            release.countDown()
        }
    }
}
