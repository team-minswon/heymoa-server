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

class NoteTopicMetricsIT(private val relay: NoteTopicRelay, private val environment: Environment) :
    AbstractIntegrationTest() {
    @Test
    fun `PUBLISH 가 시간 초과되면 발행 실패 카운터가 timeout 으로 오른다`() {
        MeterCapture().use { capture ->
            // 쓰기 명령(PUBLISH 포함)만 멈춥니다. CLIENT UNPAUSE 는 멈추지 않아 되돌릴 수 있습니다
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

    /** 앱 연결로 UNPAUSE 를 보내면 그 연결도 멈춰 있어 따로 연 연결로 보냅니다. */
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
