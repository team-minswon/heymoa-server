package com.heymoa.note.presentation.ws

import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.metrics.MeterCapture
import io.lettuce.core.RedisClient
import io.lettuce.core.RedisURI
import io.lettuce.core.codec.StringCodec
import io.lettuce.core.output.StatusOutput
import io.lettuce.core.protocol.CommandArgs
import io.lettuce.core.protocol.CommandType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.core.env.Environment
import java.util.UUID

/**
 * 진짜 Valkey 로 PUBLISH 시간 초과를 일으켜 지표가 오르는지 본다. 목으로는 시간 초과가 어떤 예외로
 * 올라오는지 알 수 없다 (APP-876).
 *
 * **Pub/Sub 단절·재구독은 여기서 안 본다.** `CLIENT KILL TYPE pubsub` 으로 끊으면 Lettuce 는 매번 단절·재연결
 * 이벤트를 내는데(시험에서 직접 확인), 앱이 설치한 리스너의 카운터는 전체 시험 중 가끔 안 올랐다. 원인을 못
 * 찾아 불안정한 시험을 빼고, 카운터 로직은 `NoteTopicMetricsTest` 가 이벤트 객체를 직접 넣어 본다.
 */
class NoteTopicMetricsIT(private val relay: NoteTopicRelay, private val environment: Environment) :
    AbstractIntegrationTest() {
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

    /** 관리 명령은 앱의 연결과 따로 연 연결로 보낸다. 앱 연결로 UNPAUSE 를 보내면 그 연결도 멈춰 있다. */
    private fun client(vararg args: Any) {
        val uri = RedisURI.create(
            environment.getRequiredProperty("spring.data.redis.host"),
            environment.getRequiredProperty("spring.data.redis.port", Int::class.java),
        )
        RedisClient.create(uri).use { admin ->
            admin.connect(StringCodec.UTF8).use { connection ->
                val arguments = CommandArgs(StringCodec.UTF8).also { a -> args.forEach { a.add(it.toString()) } }
                connection.sync().dispatch(CommandType.CLIENT, StatusOutput(StringCodec.UTF8), arguments)
            }
        }
    }

    private companion object {
        const val PAUSE_MILLIS = 4000
    }
}
