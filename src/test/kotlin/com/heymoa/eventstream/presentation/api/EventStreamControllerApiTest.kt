package com.heymoa.eventstream.presentation.api

import com.heymoa.shared.application.event.MeetingReviewConfirmedEvent
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.sse.SseFrame
import com.heymoa.support.sse.SseStream
import com.heymoa.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.time.Duration

/**
 * `GET /v1/events` 를 실제 소켓으로 연다 (APP-1331). 변경은 실제 이벤트를 트랜잭션 안에서 내고, 커밋 뒤 리스너 → 발행기 →
 * Valkey → 인스턴스당 구독자 → 연결 레지스트리 → SSE 를 그대로 탄다.
 */
class EventStreamControllerApiTest(
    private val fixtures: Fixtures,
    private val events: ApplicationEventPublisher,
    private val transactions: TransactionTemplate,
    private val objectMapper: ObjectMapper,
    private val registry: EventStreamRegistry,
) : AbstractApiTest() {
    /** 같은 컨텍스트의 다른 검사(`DrainSignalIT`)가 드레인 신호를 냈을 수 있다. 이 레지스트리의 창을 지운다. */
    @BeforeEach
    fun resetDrain() = ReflectionTestUtils.setField(registry, "closeWindow", null)

    private fun open(user: User) = SseStream.open(port, "/v1/events", "${cookieName()}=${accessToken(user)}")

    private fun confirm(noteId: String, rollback: Boolean = false) = transactions.executeWithoutResult {
        events.publishEvent(MeetingReviewConfirmedEvent(noteId))
        if (rollback) it.setRollbackOnly()
    }

    private fun data(frame: SseFrame?): Map<*, *> = objectMapper.readValue(requireNotNull(frame?.data), Map::class.java)

    private fun awaitReady(stream: SseStream): Map<*, *> {
        val ready = stream.nextEvent()
        assertThat(ready?.event).isEqualTo("ready")
        assertThat(ready?.id).isNull()
        return data(ready)
    }

    @Test
    fun `연결하면 ready 를 먼저 받고 주석 하트비트를 받는다`() {
        val f = fixtures.memberWithNote()

        open(f.user).use { stream ->
            val first = stream.next()
            assertThat(first?.event).isEqualTo("ready")
            val ready = data(first)
            assertThat(ready["v"]).isEqualTo(1)
            assertThat(ready["connectionId"] as String).hasSize(13)
            assertThat(ready["serverTime"]).isNotNull()
            // 시험 토큰 수명(30분)보다 최대 수명(25분 ± 2분)이 짧다
            assertThat((ready["maxAgeSec"] as Number).toLong()).isBetween(23 * 60L, 27 * 60L)

            val heartbeat = stream.next(Duration.ofSeconds(3))
            assertThat(heartbeat?.isComment).isTrue()
            assertThat(heartbeat?.comment).isEqualTo("keepalive")
        }
    }

    @Test
    fun `ready 뒤에 커밋된 변경은 같은 워크스페이스 멤버에게 note_changed 로 온다`() {
        val f = fixtures.memberWithNote()

        open(f.user).use { stream ->
            awaitReady(stream)
            confirm(f.noteId)

            val hint = stream.nextEvent()
            assertThat(hint?.event).isEqualTo("note.changed")
            assertThat(hint?.id).isNull()
            assertThat(data(hint)).isEqualTo(
                mapOf("workspaceId" to f.workspaceId, "noteId" to f.noteId, "aspects" to listOf("analysis")),
            )
        }
    }

    @Test
    fun `롤백된 변경은 힌트를 내지 않는다`() {
        val f = fixtures.memberWithNote()
        val committed = requireNotNull(fixtures.note(f.project).id)

        open(f.user).use { stream ->
            awaitReady(stream)
            confirm(f.noteId, rollback = true)
            // 발행은 한 줄로 나가므로 뒤에 커밋한 것이 먼저 오면 롤백된 것은 나가지 않은 것이다
            confirm(committed)

            assertThat(data(stream.nextEvent())["noteId"]).isEqualTo(committed)
            assertThat(stream.nextEvent(Duration.ofMillis(800))).isNull()
        }
    }

    @Test
    fun `소속이 아닌 워크스페이스의 변경은 받지 않는다`() {
        val mine = fixtures.memberWithNote()
        val others = fixtures.memberWithNote()

        open(mine.user).use { stream ->
            awaitReady(stream)
            confirm(others.noteId)
            confirm(mine.noteId)

            assertThat(data(stream.nextEvent())["noteId"]).isEqualTo(mine.noteId)
            assertThat(stream.nextEvent(Duration.ofMillis(800))).isNull()
        }
    }

    /** 시험 설정의 사용자당 상한은 3 이다. */
    @Test
    fun `사용자당 상한을 넘는 새 연결은 거절되고 기존 연결은 유지된다`() {
        val f = fixtures.memberWithNote()
        val streams = List(3) { open(f.user).also(::awaitReady) }
        try {
            open(f.user).use { rejected ->
                assertThat(rejected.status).isEqualTo(429)
                assertThat(rejected.errorBody).contains("EVENT_STREAM_CONNECTION_LIMIT_EXCEEDED")
            }

            confirm(f.noteId)

            streams.forEach { assertThat(it.nextEvent()?.event).isEqualTo("note.changed") }
        } finally {
            streams.forEach(SseStream::close)
        }
    }
}
