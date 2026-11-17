package com.heymoa.eventstream.infra.valkey

import com.heymoa.shared.domain.NoteChangeAspect
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.shared.infra.UserEventStreamMetrics
import com.heymoa.shared.infra.UserEventStreamProperties
import com.heymoa.support.metrics.MeterCapture
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.data.redis.RedisConnectionFailureException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ValkeyUserEventHintPublisherTest {
    private val hint = UserEventHint.NoteChanged("0HZX2K7M9Q4AH", "0HZX2K7M9Q4AF", setOf(NoteChangeAspect.ANALYSIS))
    private val metrics = UserEventStreamMetrics()
    private val executors = mutableListOf<ThreadPoolTaskExecutor>()

    @AfterEach
    fun shutdown() = executors.forEach(ThreadPoolTaskExecutor::shutdown)

    private fun publisher(redis: StringRedisTemplate, queueCapacity: Int = 10, enabled: Boolean = true) =
        UserEventStreamProperties(enabled = enabled, publishQueueCapacity = queueCapacity).let { properties ->
            val executor = UserEventHintExecutorConfig().userEventHintExecutor(properties, metrics)
                .apply { initialize() }
                .also(executors::add)
            ValkeyUserEventHintPublisher(redis, JsonMapper.builder().build(), properties, metrics, executor)
        }

    @Test
    fun `Valkey 가 막혀 있어도 publish 는 기다리지 않고 큐가 차면 버리고 센다`() {
        val release = CountDownLatch(1)
        val redis = mockk<StringRedisTemplate> {
            every { convertAndSend(any(), any()) } answers {
                release.await(10, TimeUnit.SECONDS)
                1L
            }
        }
        val publisher = publisher(redis, queueCapacity = 2)

        MeterCapture().use { meters ->
            val started = System.nanoTime()
            repeat(5) { publisher.publish(hint) }
            val elapsed = Duration.ofNanos(System.nanoTime() - started)

            assertThat(elapsed).isLessThan(Duration.ofMillis(500))
            assertThat(meters.counter(UserEventStreamMetrics.DROPPED, "reason", "queue_full")).isEqualTo(2.0)

            release.countDown()
            awaitCounter(meters, UserEventStreamMetrics.PUBLISHED, 3.0, "kind", UserEventHint.NOTE_CHANGED)
        }
        verify {
            redis.convertAndSend(
                "heymoa:hint:ws:0HZX2K7M9Q4AH",
                match<Any> {
                    it.toString().contains("\"note.changed\"")
                },
            )
        }
    }

    @Test
    fun `보내기가 실패하면 publish 는 그대로 돌아오고 실패 카운터가 오른다`() {
        val redis = mockk<StringRedisTemplate> {
            every { convertAndSend(any(), any()) } throws RedisConnectionFailureException("down")
        }
        val publisher = publisher(redis)

        MeterCapture().use { meters ->
            publisher.publish(hint)

            awaitCounter(meters, UserEventStreamMetrics.PUBLISH_FAILURE, 1.0, "reason", "connection")
        }
    }

    @Test
    fun `꺼져 있으면 아무것도 보내지 않는다`() {
        val redis = mockk<StringRedisTemplate>()
        val publisher = publisher(redis, enabled = false)

        publisher.publish(hint)
        Thread.sleep(100)

        verify(exactly = 0) { redis.convertAndSend(any(), any()) }
    }

    private fun awaitCounter(meters: MeterCapture, name: String, expected: Double, vararg tags: String) {
        val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (meters.counter(name, *tags) < expected && System.nanoTime() < deadline) Thread.sleep(20)
        assertThat(meters.counter(name, *tags)).isEqualTo(expected)
    }
}
