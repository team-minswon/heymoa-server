package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.outbox.domain.OutboxEventStatus
import com.heymoa.outbox.infra.persistence.OutboxEventJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.test.context.TestPropertySource
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 커밋 직후 그 행을 한 번 더 시도하는 경로 (APP-797). **poller 에는 시계가 없는 검사**라
 * 여기서 나간 것은 전부 이 경로가 보낸 것이다.
 *
 * 지키는 것: 커밋해야 나간다 · 미룬 행은 안 나간다 · poller 와 같은 행을 둘이 안 보낸다.
 * 시도를 잃어도 행이 PENDING 으로 남아 poller 가 보내므로 유실은 아니다.
 */
@TestPropertySource(properties = ["outbox.kick.enabled=true"])
@Import(OutboxCommitKickIT.ProbeConfig::class)
class OutboxCommitKickIT(
    private val repository: OutboxEventRepository,
    private val jpa: OutboxEventJpaRepository,
    private val handler: PublishOutboxHandler,
    private val probe: KickProbeDispatcher,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    class KickProbeDispatcher : OutboxDispatcher {
        override val eventType = "KICK_PROBE"
        val sent = CopyOnWriteArrayList<Long>()
        val threads = CopyOnWriteArrayList<String>()

        @Volatile
        var gate: CountDownLatch? = null

        @Volatile
        var entered = CountDownLatch(1)

        override fun dispatch(event: OutboxEvent) {
            entered.countDown()
            gate?.await(5, TimeUnit.SECONDS)
            threads += Thread.currentThread().name
            sent += requireNotNull(event.id)
        }
    }

    @TestConfiguration
    class ProbeConfig {
        @Bean
        fun kickProbeDispatcher() = KickProbeDispatcher()
    }

    @BeforeEach
    fun reset() {
        probe.sent.clear()
        probe.threads.clear()
        probe.gate = null
        probe.entered = CountDownLatch(1)
    }

    private fun event(now: Instant = Instant.now(), deferUntil: Instant? = null) =
        OutboxEvent.of("KICK_PROBE", "AGG0000000001", payload = mapOf("id" to "1"), now = now)
            .also { e -> deferUntil?.let { e.deferUntil(it) } }

    private fun waitUntil(timeout: Duration = Duration.ofSeconds(5), condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + timeout.toNanos()
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(20)
        }
        return condition()
    }

    @Test
    fun `커밋하면 poller 를 기다리지 않고 발행하고 PUBLISHED 로 굳힌다`() {
        val id = transactionTemplate.execute { requireNotNull(repository.save(event()).id) }!!

        assertThat(waitUntil { probe.sent.contains(id) }).isTrue()
        assertThat(waitUntil { jpa.findById(id).get().status == OutboxEventStatus.PUBLISHED }).isTrue()
    }

    /** `@EnableAsync` 가 빠지면 리스너가 요청 스레드에서 돌고 응답이 SQS 를 기다린다. 오류 없이 조용히 그렇게 된다. */
    @Test
    fun `전용 풀 스레드에서 발행한다 - 요청 스레드가 아니다`() {
        val id = transactionTemplate.execute { requireNotNull(repository.save(event()).id) }!!

        assertThat(waitUntil { probe.sent.contains(id) }).isTrue()
        assertThat(probe.threads).allMatch { it.startsWith("outbox-kick-") }
    }

    @Test
    fun `롤백하면 발행하지 않는다`() {
        transactionTemplate.executeWithoutResult {
            repository.save(event())
            it.setRollbackOnly()
        }

        Thread.sleep(500)
        assertThat(probe.sent).isEmpty()
        assertThat(jpa.count()).isZero()
    }

    @Test
    fun `트랜잭션 밖에서 저장하면 시도하지 않는다 - poller 가 보낸다`() {
        val id = requireNotNull(repository.save(event()).id)

        Thread.sleep(500)
        assertThat(probe.sent).isEmpty()
        assertThat(jpa.findById(id).get().status).isEqualTo(OutboxEventStatus.PENDING)
    }

    @Test
    fun `미룬 행은 미룬 시각 전에 나가지 않는다`() {
        val id = transactionTemplate.execute {
            requireNotNull(repository.save(event(deferUntil = Instant.now().plusSeconds(3600))).id)
        }!!

        Thread.sleep(500)
        assertThat(probe.sent).isEmpty()
        assertThat(jpa.findById(id).get().status).isEqualTo(OutboxEventStatus.PENDING)
    }

    /** kick 이 집은 동안 poller 가 같은 행을 집으면 두 번 나간다. 잠금이 그것을 막는다. */
    @Test
    fun `kick 이 보내는 동안 poller 는 같은 행을 집지 못한다`() {
        probe.gate = CountDownLatch(1)
        val id = transactionTemplate.execute { requireNotNull(repository.save(event()).id) }!!
        assertThat(probe.entered.await(5, TimeUnit.SECONDS)).isTrue()

        val pollerFound = handler.publishNext()
        probe.gate!!.countDown()

        assertThat(pollerFound).isFalse()
        assertThat(waitUntil { jpa.findById(id).get().status == OutboxEventStatus.PUBLISHED }).isTrue()
        assertThat(probe.sent).containsExactly(id)
    }
}
