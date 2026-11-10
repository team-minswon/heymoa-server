package com.heymoa.outbox.infra

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 가득 차도 제출이 던지지 않아야 한다. `@Async` 의 제출은 요청 스레드의 커밋 콜백 안에서 일어나서,
 * 거부 예외가 새면 이미 커밋된 요청이 오류로 끝난다. 버려진 행은 poller 가 보낸다.
 */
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
