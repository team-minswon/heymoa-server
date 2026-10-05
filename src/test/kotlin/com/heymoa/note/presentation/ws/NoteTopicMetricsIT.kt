package com.heymoa.note.presentation.ws

import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.support.ws.RecordingBrokerChannel
import io.lettuce.core.RedisClient
import io.lettuce.core.RedisURI
import io.lettuce.core.codec.StringCodec
import io.lettuce.core.output.IntegerOutput
import io.lettuce.core.output.StatusOutput
import io.lettuce.core.protocol.CommandArgs
import io.lettuce.core.protocol.CommandType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.core.env.Environment
import java.time.Duration
import java.util.UUID

/**
 * 진짜 Valkey 로 두 사건을 일으켜 지표가 오르는지 본다. 목으로는 Lettuce 가 단절을 어떻게 알리는지,
 * 시간 초과가 어떤 예외로 올라오는지를 알 수 없다 (APP-876).
 */
class NoteTopicMetricsIT(
    private val relay: NoteTopicRelay,
    private val recorded: RecordingBrokerChannel,
    private val environment: Environment,
) : AbstractIntegrationTest() {
    @Test
    fun `PUBLISH 가 시간 초과되면 발행 실패 카운터가 timeout 으로 오른다`() {
        MeterCapture().use { capture ->
            // 쓰기 명령(PUBLISH 포함)만 멈춘다. CLIENT UNPAUSE 는 멈추지 않아 되돌릴 수 있다
            client("PAUSE", PAUSE_MILLIS, "WRITE")
            try {
                assertThatThrownBy { relay.publish(UUID.randomUUID().toString(), NoteTopicMessage.MeetingStarted()) }
                    .isInstanceOf(Exception::class.java)
            } finally {
                client("UNPAUSE")
            }

            assertThat(capture.counter("note.topic.publish.failure", "reason", "timeout")).isEqualTo(1.0)
            assertThat(capture.counter("note.topic.publish.failure", "reason", "other")).isEqualTo(0.0)
        }
    }

    @Test
    fun `구독 연결을 끊으면 단절과 재구독이 오르고 그 뒤에도 배달된다`() {
        MeterCapture().use { capture ->
            val noteId = UUID.randomUUID().toString()
            recorded.reset()
            // 구독이 선 뒤에 끊는다 — 첫 연결을 재구독으로 세지 않는 것도 이 시험이 지킨다
            relay.publish(noteId, NoteTopicMessage.MeetingStarted())
            assertThat(recorded.awaitAtLeast("/topic/notes/$noteId", 1)).isTrue()

            client("KILL", "TYPE", "pubsub")

            assertThat(await { capture.counter("note.topic.subscription.disconnect") >= 1.0 }).isTrue()
            assertThat(await { capture.counter("note.topic.subscription.resubscribe") >= 1.0 }).isTrue()
            assertThat(capture.gauge("note.topic.subscription.last_disconnect_timestamp_seconds")).isGreaterThan(0.0)

            // 다시 붙은 직후엔 구독 복구가 한 걸음 늦을 수 있어, 올 때까지 발행한다
            val delivered = await {
                relay.publish(noteId, NoteTopicMessage.MeetingEnded())
                recorded.awaitAtLeast("/topic/notes/$noteId", 2, Duration.ofMillis(300))
            }
            assertThat(delivered).`as`("재연결 뒤에도 구독이 복구되어 배달된다").isTrue()
        }
    }

    /** 관리 명령은 앱의 연결과 따로 연 연결로 보낸다. 앱 연결로 UNPAUSE 를 보내면 그 연결도 멈춰 있다. */
    private fun client(vararg args: Any) {
        val uri = RedisURI.create(
            environment.getRequiredProperty("spring.data.redis.host"),
            environment.getRequiredProperty("spring.data.redis.port", Int::class.java),
        )
        RedisClient.create(uri).use { admin ->
            admin.connect(StringCodec.UTF8).use { connection ->
                val arguments = CommandArgs(StringCodec.UTF8).also { a -> args.forEach { a.add(it.toString()) } }
                // KILL 은 정수, 나머지는 상태 응답이다
                if (args.first() == "KILL") {
                    connection.sync().dispatch(CommandType.CLIENT, IntegerOutput(StringCodec.UTF8), arguments)
                } else {
                    connection.sync().dispatch(CommandType.CLIENT, StatusOutput(StringCodec.UTF8), arguments)
                }
            }
        }
    }

    private fun await(condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos()
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(50)
        }
        return condition()
    }

    private companion object {
        const val PAUSE_MILLIS = 4000
    }
}
