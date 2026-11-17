package com.heymoa.note.presentation.ws

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import io.lettuce.core.RedisChannelHandler
import io.lettuce.core.RedisCommandTimeoutException
import io.lettuce.core.RedisConnectionStateListener
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import org.springframework.dao.QueryTimeoutException
import org.springframework.data.redis.RedisConnectionFailureException
import org.springframework.stereotype.Component
import java.net.SocketAddress
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** 주입받은 `MeterRegistry` 는 OTel 로 안 나가므로 `Metrics.globalRegistry` 에 씁니다(`TranscriptionMetrics` 참고). */
@Component
class NoteTopicMetrics(private val clock: Clock) {
    private val registry = Metrics.globalRegistry

    init {
        PublishFailure.entries.forEach { publishFailure(it).increment(0.0) }
        (MESSAGE_TYPES + UNKNOWN_TYPE).forEach { type -> RESULTS.forEach { delivery(type, it).increment(0.0) } }
        registry.counter(DISCONNECT).increment(0.0)
        registry.counter(RESUBSCRIBE).increment(0.0)
        gauge(LAST_DISCONNECT) { LAST_DISCONNECT_SECONDS.get() }
    }

    fun publishFailed(cause: Throwable) = publishFailure(classify(cause)).increment()

    fun delivered(type: String) = delivery(type, SUCCESS).increment()

    fun deliveryFailed(type: String?) = delivery(type ?: UNKNOWN_TYPE, FAILURE).increment()

    fun subscriptionListener(): RedisConnectionStateListener = object : RedisConnectionStateListener {
        private val disconnected = AtomicBoolean()

        override fun onRedisConnected(connection: RedisChannelHandler<*, *>, socketAddress: SocketAddress) {
            if (connection !is StatefulRedisPubSubConnection<*, *>) return
            if (disconnected.getAndSet(false)) registry.counter(RESUBSCRIBE).increment()
        }

        override fun onRedisDisconnected(connection: RedisChannelHandler<*, *>) {
            if (connection !is StatefulRedisPubSubConnection<*, *>) return
            disconnected.set(true)
            LAST_DISCONNECT_SECONDS.set(clock.instant().epochSecond)
            registry.counter(DISCONNECT).increment()
        }
    }

    private fun publishFailure(reason: PublishFailure) =
        registry.counter(PUBLISH_FAILURE, "reason", reason.name.lowercase())

    private fun delivery(type: String, result: String) = registry.counter(DELIVERY, "type", type, "result", result)

    enum class PublishFailure { TIMEOUT, CONNECTION, OTHER }

    companion object {
        const val PUBLISH_FAILURE = "note.topic.publish.failure"
        const val DELIVERY = "note.topic.delivery"
        const val DISCONNECT = "note.topic.subscription.disconnect"
        const val RESUBSCRIBE = "note.topic.subscription.resubscribe"
        const val LAST_DISCONNECT = "note.topic.subscription.last_disconnect_timestamp_seconds"
        private const val UNKNOWN_TYPE = "unknown"
        private const val SUCCESS = "success"
        private const val FAILURE = "failure"
        private val RESULTS = listOf(SUCCESS, FAILURE)

        private val MESSAGE_TYPES = NoteTopicMessage::class.java.getAnnotation(JsonSubTypes::class.java).value.map {
            it.name
        }

        private val LAST_DISCONNECT_SECONDS = AtomicLong()
        private val gaugeSources = ConcurrentHashMap<String, () -> Number>()

        /** Micrometer 는 이름당 하나만 등록해 먼저 만든 인스턴스의 함수가 남으므로, 이름별 원본 함수를 갈아 끼워 마지막 인스턴스 값을 읽습니다. */
        internal fun gauge(name: String, source: () -> Number) {
            gaugeSources[name] = source
            Gauge.builder(name) { gaugeSources.getValue(name)().toDouble() }.register(Metrics.globalRegistry)
        }

        /** Spring 의 시간 초과 예외로 오든 Lettuce 의 것이 원인 사슬에 있든 시간 초과입니다. */
        internal fun classify(cause: Throwable): PublishFailure {
            val chain = generateSequence(cause) { it.cause?.takeIf { next -> next !== it } }.take(CAUSE_DEPTH).toList()
            return when {
                chain.any {
                    it is QueryTimeoutException || it is RedisCommandTimeoutException
                } -> PublishFailure.TIMEOUT

                chain.any { it is RedisConnectionFailureException } -> PublishFailure.CONNECTION

                else -> PublishFailure.OTHER
            }
        }

        private const val CAUSE_DEPTH = 8
    }
}
