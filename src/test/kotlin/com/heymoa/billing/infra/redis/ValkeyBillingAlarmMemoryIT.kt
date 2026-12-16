package com.heymoa.billing.infra.redis

import ch.qos.logback.classic.Level
import com.heymoa.billing.application.BillingAlarmMemoryPort
import com.heymoa.billing.application.BillingMetrics
import com.heymoa.billing.application.BillingWatchCounts
import com.heymoa.billing.application.BillingWatchRepository
import com.heymoa.billing.application.WatchBillingHandler
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.log.LogCapture
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class ValkeyBillingAlarmMemoryIT(private val memory: BillingAlarmMemoryPort) : AbstractIntegrationTest() {
    private val one = BillingWatchCounts(reviewAttempts = 1)

    @BeforeEach
    @AfterEach
    fun forget() = memory.forget()

    @Test
    fun `같은 시각에 돈 감시 핸들러들은 같은 건수를 한 번만 남기고 새로 뜬 핸들러도 다시 남기지 않는다`() {
        LogCapture(WatchBillingHandler::class).use { log ->
            Executors.newFixedThreadPool(INSTANCES).use { pool ->
                val alarmed = pool.invokeAll(List(INSTANCES) { Callable { handler().watch(Instant.now()) } })
                assertThat(alarmed.count { it.get() }).isEqualTo(1)
            }
            assertThat(handler().watch(Instant.now())).isFalse()

            assertThat(log.lines("결제 이상 감지", Level.ERROR)).hasSize(1)
        }
    }

    @Test
    fun `반복 시간이 지나거나 건수가 바뀌거나 기억을 지우면 다시 남긴다`() {
        val short = Duration.ofMillis(200)
        assertThat(memory.rememberIfDue(one, short)).isTrue()
        await().atMost(Duration.ofSeconds(5)).until { memory.rememberIfDue(one, Duration.ofHours(1)) }

        assertThat(memory.rememberIfDue(one.copy(stalledAttempts = 2), Duration.ofHours(1))).isTrue()
        assertThat(memory.rememberIfDue(one.copy(stalledAttempts = 2), Duration.ofHours(1))).isFalse()

        memory.forget()
        assertThat(memory.rememberIfDue(one, Duration.ofHours(1))).isTrue()
    }

    private fun handler(): WatchBillingHandler {
        val repository = mockk<BillingWatchRepository> {
            every { flagOverdueCharges(any(), any()) } returns emptyList()
            every { count(any(), any(), any(), any()) } returns one
        }
        return WatchBillingHandler(repository, BillingProperties(), BillingMetrics(Clock.systemUTC()), memory)
    }

    private companion object {
        const val INSTANCES = 4
    }
}
