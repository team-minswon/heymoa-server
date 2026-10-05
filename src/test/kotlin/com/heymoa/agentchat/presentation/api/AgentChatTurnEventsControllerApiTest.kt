package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.application.StartAgentChatTurnHandler
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.AgentChatFrames
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.TurnStreams
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.support.sse.SseStream
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import java.time.Duration
import java.time.Instant

/**
 * `GET …/turns/{turnId}/events`. 검증 → 폴링 → 정산 → 닫기가 한 요청 안에 다 들어가는 유일한 경로다.
 * 실제 소켓으로 연다 — 열어 둔 채 프레임을 쓰고, 중간에 끊는 것이 이 엔드포인트의 본질이다.
 */
class AgentChatTurnEventsControllerApiTest(
    private val turnRepository: AgentChatTurnRepository,
    private val startHandler: StartAgentChatTurnHandler,
    private val streams: TurnStreams,
    private val fixtures: Fixtures,
    private val pump: AgentChatStreamPump,
) : AbstractApiTest() {
    private data class Turn(val f: MemberWithNote, val chatId: String, val turnId: String)

    private fun turn(): Turn {
        val f = fixtures.memberWithNote()
        val chatId =
            requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)
        return Turn(f, chatId, startHandler.start(f.userId, chatId, "질문", emptyList()))
    }

    private fun three(t: Turn): List<String> = streams.xadd(
        t.turnId,
        AgentChatFrames.messageStart(),
        AgentChatFrames.token("안"),
        AgentChatFrames.thinking("생각"),
    )

    private fun open(t: Turn, after: String? = null, lastEventId: String? = null, user: MemberWithNote = t.f) =
        SseStream.open(
            port,
            "/v1/agent-chats/${t.chatId}/turns/${t.turnId}/events",
            "${cookieName()}=${accessToken(user.user)}",
            after,
            lastEventId,
        )

    private fun awaitNoActiveStreams() {
        val deadline = Instant.now().plusSeconds(15)
        while (pump.openStreams > 0 && Instant.now().isBefore(deadline)) Thread.sleep(100)
        assertThat(pump.openStreams).isZero()
    }

    /** APP-879 */
    @Test
    fun `커서를 어디로 줬는지가 attach 카운터의 cursor 라벨로 갈린다`() {
        val t = turn()
        val ids = three(t)

        MeterCapture().use { meters ->
            open(t).use { it.events(3) }
            open(t, after = ids[0]).use { it.nextEvent() }
            open(t, lastEventId = ids[0]).use { it.nextEvent() }
            open(t, after = ids[0], lastEventId = ids[1]).use { it.nextEvent() }

            assertThat(meters.counter("agentchat.stream.attach", "cursor", "none")).isEqualTo(1.0)
            assertThat(meters.counter("agentchat.stream.attach", "cursor", "after")).isEqualTo(2.0)
            assertThat(meters.counter("agentchat.stream.attach", "cursor", "last_event_id")).isEqualTo(1.0)
        }
    }

    /** 1 */
    @Test
    fun `after 가 없으면 있는 프레임을 순서대로 entry id 와 함께 준다`() {
        val t = turn()
        val ids = three(t)

        open(t).use { stream ->
            val frames = stream.events(3)
            assertThat(frames.map { it.id }).isEqualTo(ids)
            assertThat(frames.map { it.event }).containsExactly("message_start", "token", "thinking_delta")
            assertThat(frames[1].data).isEqualTo("""{"delta":"안"}""")
        }
    }

    /** 2 */
    @Test
    fun `after 가 둘째 id 면 셋째만 온다`() {
        val t = turn()
        val ids = three(t)

        open(t, after = ids[1]).use { stream ->
            assertThat(stream.nextEvent()?.id).isEqualTo(ids[2])
            assertThat(stream.nextEvent(Duration.ofMillis(500))).isNull()
        }
    }

    /** 3 */
    @Test
    fun `after 가 마지막 id 면 아무것도 안 오고 하트비트만 온다`() {
        val t = turn()
        val ids = three(t)

        open(t, after = ids[2]).use { stream ->
            val first = stream.next(Duration.ofSeconds(5))
            assertThat(first?.isComment).isTrue()
            assertThat(first?.comment).isEqualTo("keepalive")
        }
    }

    /** 4 */
    @Test
    fun `Last-Event-ID 헤더도 after 와 같은 뜻이고 둘 다 있으면 쿼리가 이긴다`() {
        val t = turn()
        val ids = three(t)

        open(t, lastEventId = ids[1]).use { stream ->
            assertThat(stream.nextEvent()?.id).isEqualTo(ids[2])
        }
        open(t, after = ids[1], lastEventId = ids[0]).use { stream ->
            assertThat(stream.nextEvent()?.id).isEqualTo(ids[2])
            assertThat(stream.nextEvent(Duration.ofMillis(500))).isNull()
        }
    }

    /** 5 — 폴링 주기가 200ms 다. 여유를 두고 1초 안에 온다고 본다. */
    @Test
    fun `열어 둔 채 쓴 프레임이 곧 온다`() {
        val t = turn()

        open(t).use { stream ->
            val id = streams.xadd(t.turnId, AgentChatFrames.token("새"))
            val frame = stream.nextEvent(Duration.ofSeconds(1))
            assertThat(frame?.id).isEqualTo(id)
        }
    }

    /** 6 — 정산이 전송보다 먼저다. web 은 message_end 를 받자마자 히스토리를 다시 읽는다. */
    @Test
    fun `message_end 를 받은 시점에 히스토리에 답이 있고 스트림이 닫힌다`() {
        val t = turn()
        streams.xadd(t.turnId, AgentChatFrames.token("안"))

        open(t).use { stream ->
            assertThat(stream.nextEvent()?.event).isEqualTo("token")
            streams.xadd(t.turnId, AgentChatFrames.messageEnd("안녕"))
            assertThat(stream.nextEvent()?.event).isEqualTo("message_end")
            given().cookie(cookieName(), accessToken(t.f.user))
                .get("/v1/agent-chats/{chatId}/messages", t.chatId)
                .then()
                .statusCode(200)
                .body("data.lastTurn.status", equalTo("COMPLETED"))
                .body("data.messages[1].role", equalTo("ASSISTANT"))
                .body("data.messages[1].content", equalTo("안녕"))
            assertThat(stream.awaitEnd()).isTrue()
        }
    }

    /** 7 */
    @Test
    fun `error 뒤에 정산이 쓴 turn_failed 가 이어 오고 닫힌다`() {
        val t = turn()
        streams.xadd(t.turnId, AgentChatFrames.token("부분"), AgentChatFrames.error())

        open(t).use { stream ->
            assertThat(stream.events(3).map { it.event }).containsExactly("token", "error", "turn_failed")
            assertThat(stream.awaitEnd()).isTrue()
        }
        assertThat(turnRepository.findById(t.turnId)?.status).isEqualTo(AgentChatTurnStatus.FAILED)
    }

    /** 8 */
    @Test
    fun `승인 카드를 받으면 닫히고 턴은 승인 대기다`() {
        val t = turn()
        streams.xadd(
            t.turnId,
            AgentChatFrames.toolCallStart("tc-w", "linear.create_issue"),
            AgentChatFrames.toolApprovalRequest("0K9GVJT2C4AP1", "tc-w", "linear.create_issue"),
        )

        open(t).use { stream ->
            assertThat(stream.events(2).map { it.event }).containsExactly("tool_call_start", "tool_approval_request")
            assertThat(stream.awaitEnd()).isTrue()
        }
        assertThat(turnRepository.findById(t.turnId)?.status).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
    }

    /** 9 — ai 가 아직 첫 프레임을 안 썼다. 열어 두고 기다린다. */
    @Test
    fun `키가 없어도 도는 턴이면 200 으로 열리고 뒤에 쓴 프레임이 온다`() {
        val t = turn()

        open(t).use { stream ->
            assertThat(stream.status).isEqualTo(200)
            assertThat(stream.next(Duration.ofSeconds(5))?.isComment).isTrue()
            val id = streams.xadd(t.turnId, AgentChatFrames.token("첫"))
            assertThat(stream.nextEvent()?.id).isEqualTo(id)
        }
    }

    /** 10 */
    @Test
    fun `키가 없고 턴이 끝났으면 410 이다`() {
        val t = turn()
        turnRepository.settle(t.turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        val stream = open(t)

        assertThat(stream.status).isEqualTo(HttpStatus.GONE.value())
        assertThat(stream.errorBody).contains("AGENT_CHAT_STREAM_GONE")
    }

    /** 11 */
    @Test
    fun `키가 있고 턴이 끝났으면 재생하고 message_end 에서 닫힌다`() {
        val t = turn()
        streams.xadd(t.turnId, AgentChatFrames.token("안"), AgentChatFrames.messageEnd("안녕"))
        turnRepository.settle(t.turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        open(t).use { stream ->
            assertThat(stream.events(2).map { it.event }).containsExactly("token", "message_end")
            assertThat(stream.awaitEnd()).isTrue()
        }
    }

    /** 12 */
    @Test
    fun `남의 대화와 다른 대화의 턴은 404 다`() {
        val t = turn()
        val other = turn()

        assertThat(open(t, user = other.f).status).isEqualTo(HttpStatus.NOT_FOUND.value())
        val crossed = SseStream.open(
            port,
            "/v1/agent-chats/${t.chatId}/turns/${other.turnId}/events",
            "${cookieName()}=${accessToken(t.f.user)}",
        )
        assertThat(crossed.status).isEqualTo(HttpStatus.NOT_FOUND.value())
        assertThat(crossed.errorBody).contains("AGENT_CHAT_TURN_NOT_FOUND")
    }

    /** 13 — 간격은 테스트 설정에서 1초로 줄였다. */
    @Test
    fun `조용하면 keepalive 주석이 온다`() {
        val t = turn()

        open(t).use { stream ->
            val frames = (1..2).map { stream.next(Duration.ofSeconds(5)) }
            assertThat(frames).allMatch { it?.comment == "keepalive" }
        }
    }

    /**
     * 15
     *
     * **연결 하나가 풀 슬롯 하나를 문다** — 상한이 실제로 걸리는 근거가 이것이다. 넘겼을 때의 거절은
     * [com.heymoa.agentchat.infra.AgentChatExecutorConfigIT] 가 「풀이 거부한다」를,
     * [AgentChatTurnEventsControllerDocsTest] 가 「거부가 503 이 된다」를 본다. **여기서 소켓을
     * 상한만큼 또 열지 않는다** — 같은 것을 세 번째로 보면서 스위트에서 가장 느린 축이 됐었다.
     */
    @Test
    fun `클라이언트가 끊으면 서버 스레드가 끝나고 턴은 그대로다`() {
        awaitNoActiveStreams()
        val t = turn()
        val stream = open(t)
        assertThat(stream.next(Duration.ofSeconds(5))).isNotNull()
        assertThat(pump.openStreams).isEqualTo(1)

        stream.close()

        awaitNoActiveStreams()
        assertThat(turnRepository.findById(t.turnId)?.status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
    }

    /** 16 */
    @Test
    fun `두 클라이언트가 둘 다 전부 받는다`() {
        val t = turn()
        val ids = three(t)

        open(t).use { a ->
            open(t).use { b ->
                assertThat(a.events(3).map { it.id }).isEqualTo(ids)
                assertThat(b.events(3).map { it.id }).isEqualTo(ids)
            }
        }
    }

    /** 17 */
    @Test
    fun `turn_cancelled 를 받으면 닫힌다`() {
        val t = turn()
        streams.xadd(t.turnId, AgentChatFrames.token("안"))
        turnRepository.settle(t.turnId, AgentChatTurnStatus.CANCELLED, null, Instant.now())
        streams.xadd(t.turnId, AgentChatFrames.turnCancelled(t.turnId))

        open(t).use { stream ->
            assertThat(stream.events(2).map { it.event }).containsExactly("token", "turn_cancelled")
            assertThat(stream.awaitEnd()).isTrue()
        }
    }
}
