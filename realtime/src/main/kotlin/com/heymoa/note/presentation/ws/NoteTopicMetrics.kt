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

/**
 * 노트 토픽 구간(Valkey PUBLISH → 구독 → STOMP)의 발행 실패·배달·구독 단절 지표 (APP-876).
 *
 * `Metrics.globalRegistry` 에 기록한다 — 주입받은 `MeterRegistry` 는 OTel 로 안 나간다(APP-405,
 * `TranscriptionMetrics` 의 KDoc). 카운터는 셀 수 있는 태그 조합마다 0 을 먼저 더해, 드문 사건이
 * `increase()` 에서 사라지지 않게 한다(APP-716). 의존이 없는 빈이라 릴레이·구독자·설정이 모두 받아도 순환이 없다.
 */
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

    /** 역직렬화부터 실패하면 `type` 을 모른다. */
    fun deliveryFailed(type: String?) = delivery(type ?: UNKNOWN_TYPE, FAILURE).increment()

    /** Pub/Sub 연결만 센다. 단절 뒤에 붙은 연결만 재구독이다(기동 때 첫 연결은 아니다). */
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

        /** 메시지 `type` 값은 `@JsonSubTypes` 이름이 원본이다. */
        private val MESSAGE_TYPES = NoteTopicMessage::class.java.getAnnotation(JsonSubTypes::class.java).value.map {
            it.name
        }

        private val LAST_DISCONNECT_SECONDS = AtomicLong()
        private val gaugeSources = ConcurrentHashMap<String, () -> Number>()

        /**
         * 이름당 하나만 레지스트리에 서므로 먼저 만든 인스턴스의 함수가 남는다. 이름별로 원본 함수를 갈아 끼워
         * 마지막 인스턴스의 값을 읽게 한다. 운영은 컨텍스트가 하나라 영향이 없고, 시험에서 컨텍스트가 여럿 떠도
         * 닫힌 컨텍스트의 값을 읽지 않는다.
         */
        internal fun gauge(name: String, source: () -> Number) {
            gaugeSources[name] = source
            Gauge.builder(name) { gaugeSources.getValue(name)().toDouble() }.register(Metrics.globalRegistry)
        }

        /**
         * Spring 의 시간 초과 예외로 오든 Lettuce 의 것이 원인 사슬에 있든 시간 초과다.
         * 공개인 것은 조립 모듈에 남은 `NoteTopicMetricsTest` 가 쓰기 때문이다(APP-995) — 테스트가 realtime 으로 옮겨질 때 `internal` 로 되돌린다.
         */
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
