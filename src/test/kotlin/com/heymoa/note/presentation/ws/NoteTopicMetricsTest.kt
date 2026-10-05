package com.heymoa.note.presentation.ws

import com.heymoa.note.presentation.ws.NoteTopicMetrics.PublishFailure
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.presentation.ws.TranscriptionSocketRegistry
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.lettuce.core.RedisCommandTimeoutException
import io.lettuce.core.StatefulRedisConnectionImpl
import io.lettuce.core.pubsub.StatefulRedisPubSubConnectionImpl
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.dao.QueryTimeoutException
import org.springframework.data.redis.RedisConnectionFailureException
import org.springframework.data.redis.connection.DefaultMessage
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.net.InetSocketAddress
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch

class NoteTopicMetricsTest :
    DescribeSpec({
        val mapper = jacksonObjectMapper()

        describe("NoteTopicMetrics") {
            it("만들어지는 즉시 모든 카운터를 0 으로 내보낸다") {
                MeterCapture().use { capture ->
                    NoteTopicMetrics(Clock.systemUTC())

                    PublishFailure.entries.forEach {
                        capture.registry.find(NoteTopicMetrics.PUBLISH_FAILURE).tag("reason", it.name.lowercase())
                            .counter()?.count() shouldBe 0.0
                    }
                    listOf("transcript.partial", "proposal.changed", "unknown").forEach { type ->
                        listOf("success", "failure").forEach { result ->
                            capture.registry.find(NoteTopicMetrics.DELIVERY).tags("type", type, "result", result)
                                .counter()?.count() shouldBe 0.0
                        }
                    }
                    capture.registry.find(NoteTopicMetrics.DISCONNECT).counter()?.count() shouldBe 0.0
                    capture.registry.find(NoteTopicMetrics.RESUBSCRIBE).counter()?.count() shouldBe 0.0
                }
            }

            it("발행 예외를 시간 초과·연결 오류·그 밖으로 가른다") {
                NoteTopicMetrics.classify(QueryTimeoutException("t")) shouldBe PublishFailure.TIMEOUT
                NoteTopicMetrics.classify(RuntimeException(RedisCommandTimeoutException("t"))) shouldBe
                    PublishFailure.TIMEOUT
                NoteTopicMetrics.classify(RedisConnectionFailureException("c")) shouldBe PublishFailure.CONNECTION
                NoteTopicMetrics.classify(IllegalStateException("x")) shouldBe PublishFailure.OTHER
            }

            it("발행 실패를 이유별로 센다") {
                MeterCapture().use { capture ->
                    val metrics = NoteTopicMetrics(Clock.systemUTC())

                    metrics.publishFailed(QueryTimeoutException("t"))
                    metrics.publishFailed(QueryTimeoutException("t"))
                    metrics.publishFailed(RedisConnectionFailureException("c"))

                    capture.counter(NoteTopicMetrics.PUBLISH_FAILURE, "reason", "timeout") shouldBe 2.0
                    capture.counter(NoteTopicMetrics.PUBLISH_FAILURE, "reason", "connection") shouldBe 1.0
                    capture.counter(NoteTopicMetrics.PUBLISH_FAILURE, "reason", "other") shouldBe 0.0
                }
            }
        }

        describe("Pub/Sub 연결 상태 리스너") {
            val address = InetSocketAddress(0)

            it("단절을 세고 마지막 단절 시각을 갱신한다") {
                MeterCapture().use { capture ->
                    val listener = NoteTopicMetrics(Clock.fixed(Instant.ofEpochSecond(1_000), ZoneOffset.UTC))
                        .subscriptionListener()

                    listener.onRedisDisconnected(mockk<StatefulRedisPubSubConnectionImpl<String, String>>())

                    capture.counter(NoteTopicMetrics.DISCONNECT) shouldBe 1.0
                    capture.gauge(NoteTopicMetrics.LAST_DISCONNECT) shouldBe 1_000.0
                }
            }

            it("단절 뒤에 다시 붙은 연결만 재구독으로 센다") {
                MeterCapture().use { capture ->
                    val listener = NoteTopicMetrics(Clock.systemUTC()).subscriptionListener()
                    val pubsub = mockk<StatefulRedisPubSubConnectionImpl<String, String>>()

                    listener.onRedisConnected(pubsub, address)
                    capture.counter(NoteTopicMetrics.RESUBSCRIBE) shouldBe 0.0

                    listener.onRedisDisconnected(pubsub)
                    listener.onRedisConnected(pubsub, address)
                    capture.counter(NoteTopicMetrics.RESUBSCRIBE) shouldBe 1.0
                }
            }

            it("Pub/Sub 이 아닌 연결의 단절은 세지 않는다") {
                MeterCapture().use { capture ->
                    val listener = NoteTopicMetrics(Clock.systemUTC()).subscriptionListener()
                    val command = mockk<StatefulRedisConnectionImpl<String, String>>()

                    listener.onRedisDisconnected(command)
                    listener.onRedisConnected(command, address)

                    capture.counter(NoteTopicMetrics.DISCONNECT) shouldBe 0.0
                    capture.counter(NoteTopicMetrics.RESUBSCRIBE) shouldBe 0.0
                }
            }
        }

        describe("NoteTopicSubscriber") {
            fun message(body: String) = DefaultMessage("heymoa:note:N1".toByteArray(), body.toByteArray())
            val frame = mapper.writeValueAsString(NoteTopicMessage.MeetingStarted())

            it("배달에 성공하면 type 별 성공을 센다") {
                MeterCapture().use { capture ->
                    val template = mockk<SimpMessagingTemplate>(relaxed = true)
                    NoteTopicSubscriber(
                        template,
                        mapper,
                        NoteTopicMetrics(Clock.systemUTC()),
                    ).onMessage(message(frame), null)

                    verify { template.convertAndSend("/topic/notes/N1", any<Any>()) }
                    capture.counter(NoteTopicMetrics.DELIVERY, "type", "meeting.started", "result", "success") shouldBe
                        1.0
                }
            }

            it("보내다 실패하면 그 type 의 실패를 센다") {
                MeterCapture().use { capture ->
                    val template = mockk<SimpMessagingTemplate>()
                    every { template.convertAndSend(any<String>(), any<Any>()) } throws IllegalStateException("x")
                    NoteTopicSubscriber(
                        template,
                        mapper,
                        NoteTopicMetrics(Clock.systemUTC()),
                    ).onMessage(message(frame), null)

                    capture.counter(NoteTopicMetrics.DELIVERY, "type", "meeting.started", "result", "failure") shouldBe
                        1.0
                    capture.counter(NoteTopicMetrics.DELIVERY, "result", "success") shouldBe 0.0
                }
            }

            it("역직렬화가 실패하면 type=unknown 실패를 센다") {
                MeterCapture().use { capture ->
                    val template = mockk<SimpMessagingTemplate>(relaxed = true)
                    NoteTopicSubscriber(
                        template,
                        mapper,
                        NoteTopicMetrics(Clock.systemUTC()),
                    ).onMessage(message("{"), null)

                    capture.counter(NoteTopicMetrics.DELIVERY, "type", "unknown", "result", "failure") shouldBe 1.0
                }
            }
        }

        describe("NoteTopicGauges") {
            it("발신 큐 깊이·소켓 수·구독 수를 현재 값으로 낸다") {
                val executor = ThreadPoolTaskExecutor().apply {
                    corePoolSize = 1
                    maxPoolSize = 1
                    queueCapacity = 5
                    initialize()
                }
                val sockets = mockk<TranscriptionSocketRegistry> { every { openCount } returns 3 }
                val interceptor = mockk<NoteTopicSubscriptionInterceptor> { every { activeSubscriptions } returns 7 }
                val release = CountDownLatch(1)
                try {
                    // 첫 작업이 스레드를 쥐고 나머지 둘은 큐에 쌓인다
                    repeat(3) { executor.execute { release.await() } }

                    MeterCapture().use { capture ->
                        NoteTopicGauges(executor, sockets, interceptor).register()

                        capture.gauge("note.topic.outbound.queue.size") shouldBe 2.0
                        capture.gauge("stomp.socket.active") shouldBe 3.0
                        capture.gauge("note.topic.subscription.active") shouldBe 7.0
                    }
                } finally {
                    release.countDown()
                    executor.shutdown()
                }
            }
        }
    })
