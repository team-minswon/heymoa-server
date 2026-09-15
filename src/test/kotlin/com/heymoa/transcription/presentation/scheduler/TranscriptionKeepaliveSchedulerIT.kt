package com.heymoa.transcription.presentation.scheduler

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.infra.TranscriptionKeepaliveSchedulerConfig.Companion.KEEPALIVE_SCHEDULER
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * **풀 이름을 되읽지 않는다.** 그건 거울이라, 선언을 고치면 검사도 같이 고치게 돼 회귀를 못
 * 잡는다. 지키려는 것은 이름이 아니라 **굶지 않는 것**이다.
 *
 * 배선이 틀리면(`scheduler` 이름 오타) 컨텍스트가 아예 안 뜨므로 그건 다른 검사가 이미 잡는다.
 * 여기서 잡는 것은 **같은 풀을 쓰게 되는 것** — 그때는 오류 없이 조용히 늦어진다.
 *
 * 그래서 여기에 작업을 직접 넣어 돌리지 않는다. 그건 풀이 비어 있다는 것만 보여서
 * `scheduler = KEEPALIVE_SCHEDULER` 를 지워도 통과한다. `@Scheduled` 가 **이 풀에서**
 * 도는 것을 봐야 한다.
 */
class TranscriptionKeepaliveSchedulerIT(
    @Qualifier("taskScheduler") private val shared: ThreadPoolTaskScheduler,
    @Qualifier(KEEPALIVE_SCHEDULER) private val keepalive: ThreadPoolTaskScheduler,
) : AbstractIntegrationTest() {
    @Test
    fun `공용 풀이 꽉 차 있어도 keepalive 는 계속 돈다`() {
        val release = CountDownLatch(1)
        val occupied = CountDownLatch(shared.poolSize)
        // 조립과 결과 재조회가 같은 주기라 같이 길어지는 상황이다
        repeat(shared.poolSize) {
            shared.execute {
                occupied.countDown()
                release.await()
            }
        }
        assertThat(occupied.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue()

        try {
            assertThat(keepaliveRanAgain()).isTrue()
        } finally {
            release.countDown()
        }
    }

    /** 이 풀에는 keepalive 하나만 물려 있다 — 끝난 작업이 늘면 그것이 돈 것이다. */
    private fun keepaliveRanAgain(): Boolean {
        val executor = keepalive.scheduledThreadPoolExecutor
        val before = executor.completedTaskCount
        val deadline = System.nanoTime() + TIMEOUT.toNanos()
        while (System.nanoTime() < deadline) {
            if (executor.completedTaskCount > before) return true
            Thread.sleep(POLL_MILLIS)
        }
        return false
    }

    private companion object {
        /** 주기(기본 3초)를 한 번 넘기느냐만 본다. 얼마나 빠른지를 재는 값이 아니다. */
        val TIMEOUT: Duration = Duration.ofSeconds(30)
        const val POLL_MILLIS = 50L
    }
}
