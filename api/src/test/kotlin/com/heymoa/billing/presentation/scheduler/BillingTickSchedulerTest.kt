package com.heymoa.billing.presentation.scheduler

import com.heymoa.billing.application.BillingMetrics
import com.heymoa.billing.application.RunBillingTickService
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BillingTickSchedulerTest {
    @Test
    fun `깨우기 한 번은 실행 tick 을 풀에서 한 번 부르고 실패를 던지지 않으며 하트비트에 세지 않는다`() {
        val ran = CountDownLatch(1)
        val run = mockk<RunBillingTickService>()
        every { run() } answers {
            ran.countDown()
            throw IllegalStateException("db down")
        }
        val metrics = mockk<BillingMetrics>(relaxed = true)
        val pool = ThreadPoolTaskScheduler().apply {
            poolSize = 1
            initialize()
        }
        try {
            val scheduler = BillingTickScheduler(run, mockk(), mockk(), mockk(), mockk(), metrics, pool)

            scheduler.wake()

            assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue()
            pool.shutdown()
            assertThat(pool.scheduledExecutor.awaitTermination(5, TimeUnit.SECONDS)).isTrue()
            verify(exactly = 1) { run() }
            verify(exactly = 0) { metrics.tick(any(), any()) }
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun `풀이 받지 않으면(종료 중) 던지지 않는다`() {
        val run = mockk<RunBillingTickService>()
        every { run() } returns 0
        val pool = ThreadPoolTaskScheduler().apply {
            poolSize = 1
            initialize()
            shutdown()
        }
        val scheduler = BillingTickScheduler(run, mockk(), mockk(), mockk(), mockk(), mockk(relaxed = true), pool)

        scheduler.wake()

        verify(exactly = 0) { run() }
    }
}
