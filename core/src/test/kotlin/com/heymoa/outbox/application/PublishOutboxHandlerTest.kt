package com.heymoa.outbox.application

import com.heymoa.outbox.application.exception.OutboxSendTimeoutException
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.outbox.domain.OutboxEventStatus
import com.heymoa.shared.infra.OutboxMetrics
import com.heymoa.support.metrics.MeterCapture
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class PublishOutboxHandlerTest :
    DescribeSpec({
        val t0 = Instant.parse("2026-10-05T00:00:00Z")
        val type = "NOTE_DELETED"

        fun clockAt(at: Instant) = Clock.fixed(at, ZoneOffset.UTC)

        class Fixture(clock: Clock, private val sends: MutableList<() -> Unit>) {
            val event = OutboxEvent.of(type, "N-1", payload = mapOf("noteId" to "N-1"), now = t0)
            val repository = mockk<OutboxEventRepository> {
                // 진짜 저장소처럼 차례가 된 PENDING 만 집는다
                every { claimPending(any(), 1) } answers {
                    val now = firstArg<Instant>()
                    listOfNotNull(
                        event.takeIf {
                            it.status == OutboxEventStatus.PENDING &&
                                !it.nextAttemptAt.isAfter(now)
                        },
                    )
                }
                // 모델은 같은 인스턴스를 돌려받는 것으로 충분하다(저장 반영은 영속 시험이 본다)
                every { save(any()) } answers { firstArg() }
                every { findOldestOverdueSince(any()) } answers
                    { t0.takeIf { event.status == OutboxEventStatus.PENDING } }
                every { countFailedByEventType() } answers {
                    if (event.status == OutboxEventStatus.FAILED) mapOf(type to 1L) else emptyMap()
                }
            }
            val dispatcher = object : OutboxDispatcher {
                override val eventType = type

                override fun dispatch(event: OutboxEvent) = sends.removeFirst()()
            }
            val metrics = OutboxMetrics(clock)
            fun handler(at: Instant) =
                PublishOutboxHandler(repository, listOf(dispatcher), emptyList(), clockAt(at), metrics)
        }

        it("기동하면 실패·재발행 카운터를 0 으로 내고 최오래 나이 게이지를 낸다") {
            MeterCapture().use { capture ->
                Fixture(clockAt(t0), mutableListOf()).handler(t0)

                listOf("timeout", "error").forEach { reason ->
                    capture.registry.find(OutboxMetrics.SEND_FAILED).tags("event_type", type, "reason", reason)
                        .counter().shouldNotBeNull().count() shouldBe 0.0
                }
                capture.registry.find(OutboxMetrics.REPUBLISHED).tags("event_type", type).counter()
                    .shouldNotBeNull().count() shouldBe 0.0
                capture.gauge(OutboxMetrics.PENDING_OLDEST_AGE) shouldBe 0.0
            }
        }

        it("전송이 시한을 넘기면 실패로 기록하고 백오프 뒤 다음 주기에 다시 보낸다") {
            MeterCapture().use { capture ->
                val sends = mutableListOf<() -> Unit>(
                    { throw OutboxSendTimeoutException("큐 발행 시한 초과", RuntimeException()) },
                    {},
                )
                val fixture = Fixture(clockAt(t0.plusSeconds(30)), sends)

                fixture.handler(t0).publishNext() shouldBe true

                // 롤백하지 않는다 -- 시도가 남고 다음 차례가 뒤로 밀린다
                fixture.event.status shouldBe OutboxEventStatus.PENDING
                fixture.event.retryCount shouldBe 1
                fixture.event.lastError shouldBe "OutboxSendTimeoutException"
                capture.counter(OutboxMetrics.SEND_FAILED, "reason", "timeout") shouldBe 1.0
                capture.counter(OutboxMetrics.SEND_FAILED, "reason", "error") shouldBe 0.0
                capture.timerCount(OutboxMetrics.SEND_DURATION, "outcome", "timeout") shouldBe 1L

                // 백오프 전 주기에는 안 집힌다
                fixture.handler(t0.plusSeconds(1)).publishNext() shouldBe false

                // 백오프가 지난 주기에 다시 집혀 나간다
                fixture.handler(fixture.event.nextAttemptAt).publishNext() shouldBe true
                fixture.event.status shouldBe OutboxEventStatus.PUBLISHED
                capture.counter(OutboxMetrics.REPUBLISHED, "event_type", type) shouldBe 1.0
                capture.timerCount(OutboxMetrics.SEND_DURATION, "outcome", "published") shouldBe 1L
            }
        }

        it("처음 보내서 성공하면 재발행으로 세지 않는다") {
            MeterCapture().use { capture ->
                val fixture = Fixture(clockAt(t0), mutableListOf({}))

                fixture.handler(t0).publishNext() shouldBe true

                capture.counter(OutboxMetrics.REPUBLISHED) shouldBe 0.0
                capture.counter(OutboxMetrics.SEND_FAILED) shouldBe 0.0
            }
        }

        it("시한이 아닌 실패는 error 로 센다") {
            MeterCapture().use { capture ->
                val fixture = Fixture(clockAt(t0), mutableListOf({ throw IllegalStateException() }))

                fixture.handler(t0).publishNext()

                capture.counter(OutboxMetrics.SEND_FAILED, "reason", "error") shouldBe 1.0
                capture.counter(OutboxMetrics.SEND_FAILED, "reason", "timeout") shouldBe 0.0
            }
        }

        it("최오래 나이는 poller 가 잰 기준에서 읽는 시각까지 자란다") {
            MeterCapture().use { capture ->
                // 게이지 시계는 기준보다 90초 뒤다 -- poller 가 멈춰도 나이가 자란다
                val fixture = Fixture(clockAt(t0.plusSeconds(90)), mutableListOf())

                fixture.handler(t0).observeOldestPending()

                capture.gauge(OutboxMetrics.PENDING_OLDEST_AGE) shouldBe 90.0
            }
        }

        it("재시도 실패와 격리된 현재 행 수를 구분하고 사라진 행 수는 0으로 돌아간다") {
            MeterCapture().use { capture ->
                val fixture = Fixture(clockAt(t0), mutableListOf())
                val handler = fixture.handler(t0)
                val gauge = capture.registry.find(OutboxMetrics.FAILED_ROWS).tag("event_type", type)
                    .gauge().shouldNotBeNull()
                gauge.value() shouldBe 0.0
                fixture.event.markFailed("Boom", t0)
                handler.observeOldestPending()
                gauge.value() shouldBe 0.0
                repeat(OutboxEvent.MAX_RETRY - 1) { fixture.event.markFailed("Boom", t0) }
                handler.observeOldestPending()
                gauge.value() shouldBe 1.0
                every { fixture.repository.countFailedByEventType() } returns emptyMap()
                handler.observeOldestPending()
                gauge.value() shouldBe 0.0
            }
        }

        it("미등록 이벤트 종류는 고정 unknown 계열에 합치고 동적 태그를 만들지 않는다") {
            MeterCapture().use { capture ->
                val fixture = Fixture(clockAt(t0), mutableListOf())
                val handler = fixture.handler(t0)
                every { fixture.repository.countFailedByEventType() } returns
                    mapOf(type to 2L, "FUTURE_A" to 3L, "FUTURE_B" to 4L)
                handler.observeOldestPending()
                capture.registry.find(OutboxMetrics.FAILED_ROWS).tag("event_type", type)
                    .gauge().shouldNotBeNull().value() shouldBe 2.0
                capture.registry.find(OutboxMetrics.FAILED_ROWS).tag("event_type", "unknown")
                    .gauge().shouldNotBeNull().value() shouldBe 7.0
                listOf("FUTURE_A", "FUTURE_B").forEach { future ->
                    capture.registry.find(OutboxMetrics.FAILED_ROWS).tag("event_type", future).gauge() shouldBe null
                }
            }
        }

        // 롤링 배포 중 옛 인스턴스가 새 이벤트를 집는 자리다. 재시도로 세면 MAX_RETRY 까지 올라 격리되고 발행이 영영 안 나간다
        it("디스패처가 없는 이벤트는 재시도로 세지 않고 미뤘다가 아는 인스턴스가 집어 보낸다") {
            val fixture = Fixture(clockAt(t0), mutableListOf({}))

            PublishOutboxHandler(fixture.repository, emptyList(), emptyList(), clockAt(t0), fixture.metrics)
                .publishNext() shouldBe true

            fixture.event.status shouldBe OutboxEventStatus.PENDING
            fixture.event.retryCount shouldBe 0
            fixture.event.nextAttemptAt shouldBe t0.plusSeconds(60)
            fixture.handler(t0.plusSeconds(59)).publishNext() shouldBe false
            fixture.handler(t0.plusSeconds(60)).publishNext() shouldBe true
            fixture.event.status shouldBe OutboxEventStatus.PUBLISHED
        }

        it("같은 eventType 디스패처가 둘이면 기동에서 실패한다") {
            val fixture = Fixture(clockAt(t0), mutableListOf())

            shouldThrow<IllegalArgumentException> {
                PublishOutboxHandler(
                    fixture.repository,
                    listOf(fixture.dispatcher, fixture.dispatcher),
                    emptyList(),
                    clockAt(t0),
                    fixture.metrics,
                )
            }
        }

        it("큐로 넘기는 표의 줄을 그 목적지로 보내고 디스패처와 eventType 이 겹치면 기동에서 실패한다") {
            val fixture = Fixture(clockAt(t0), mutableListOf())
            val sent = mutableListOf<ProduceMessageCommand>()
            val producer = mockk<MessageProducer> { every { send(capture(sent)) } just Runs }
            val routes = OutboxQueueRoutes(producer, type to Destination.AI)
            val saved = OutboxEvent.restore(
                7L, type, null, "N-1", emptyMap(), OutboxEventStatus.PENDING, 0, null, t0, null, t0, t0,
            )
            every { fixture.repository.claimPending(any(), 1) } returns listOf(saved)

            PublishOutboxHandler(fixture.repository, emptyList(), listOf(routes), clockAt(t0), fixture.metrics)
                .publishNext() shouldBe true

            sent.single().destination shouldBe Destination.AI
            sent.single().message.eventId shouldBe 7L
            saved.status shouldBe OutboxEventStatus.PUBLISHED
            shouldThrow<IllegalArgumentException> {
                PublishOutboxHandler(
                    fixture.repository,
                    listOf(fixture.dispatcher),
                    listOf(routes),
                    clockAt(t0),
                    fixture.metrics,
                )
            }
        }
    })
