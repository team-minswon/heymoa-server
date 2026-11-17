package com.heymoa.outbox.infra

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class OutboxKickExecutorConfigTest {
    @Test
    fun `풀과 대기열이 가득 차도 제출은 예외 없이 버려진다`() {
        val executor = OutboxKickExecutorConfig().outboxKickExecutor().apply { initialize() }
        val gate = CountDownLatch(1)
        val ran = AtomicInteger()
        try {
            repeat(2 + 200 + 50) { executor.execute { gate.await(5, TimeUnit.SECONDS).also { ran.incrementAndGet() } } }

            gate.countDown()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (ran.get() < 202 && System.nanoTime() < deadline) Thread.sleep(10)

            assertThat(ran.get()).isEqualTo(202)
        } finally {
            gate.countDown()
            executor.shutdown()
        }
    }
}
