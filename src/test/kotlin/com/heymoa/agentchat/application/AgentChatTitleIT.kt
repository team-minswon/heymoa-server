package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.UserEventHints
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.AgentChatFrames
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.LiveTurn
import com.heymoa.support.fixture.TurnStreams
import com.heymoa.support.mockserver.MockServers
import com.heymoa.support.outbox.OutboxDrain
import io.mockk.mockk
import io.mockk.verify
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * 대화 제목의 출처 규칙(APP-1431). 첫 질문 → 그 질문을 세울 때 AI 제목 한 번(APP-1443) → 사용자 이름은 무엇도 덮지 않는다.
 * ai 는 공유 목 서버이고 아웃박스는 [OutboxDrain] 이 그 자리에서 소비자까지 잇는다.
 */
class AgentChatTitleIT(
    private val fixtures: Fixtures,
    private val streams: TurnStreams,
    private val settle: SettleAgentChatTurnHandler,
    private val startTurn: StartAgentChatTurnHandler,
    private val rename: RenameAgentChatService,
    private val agentChatRepository: AgentChatRepository,
    private val messageRepository: AgentChatMessageRepository,
    private val deleteChat: DeleteAgentChatService,
    private val drain: OutboxDrain,
    private val jdbc: JdbcTemplate,
    private val transactions: TransactionTemplate,
    private val objectMapper: ObjectMapper,
) : AbstractIntegrationTest() {
    private fun chat(chatId: String): AgentChat = requireNotNull(agentChatRepository.findById(chatId))

    private fun requests(chatId: String): Int = jdbc.queryForObject(
        "select count(*) from outbox_events where event_type = 'TITLE_REQUESTED' and aggregate_id = ?",
        Int::class.java,
        chatId,
    )!!

    private fun updatedAt(chatId: String): Instant =
        jdbc.queryForObject("select updated_at from agent_chats where id = ?", Instant::class.java, chatId)!!

    private fun complete(t: LiveTurn, answer: String = "배포 게이트는 금요일에 켭니다.") {
        streams.xadd(t.turnId, AgentChatFrames.messageStart(), AgentChatFrames.messageEnd(answer))
        assertThat(settle.settle(t.chatId, t.turnId, Settler.PUMP)).isTrue()
    }

    private fun nextTurn(t: LiveTurn, message: String) =
        LiveTurn(t.f, t.chatId, startTurn.start(t.f.userId, t.chatId, message, emptyList()))

    private fun aiTitle(title: String) = MockServers.ai.enqueue(
        MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
            .setBody("""{"title":"$title"}"""),
    )

    @Test
    fun `첫 질문 제목은 범위 칩을 빼고 칩만 있으면 새 대화로 남는다`() {
        val withText = fixtures.liveTurn(ScopeRefKind.NOTE, message = "@[9월 킥오프](noteId:0HZX2K7M9Q4AC) 에서 정한 일정 알려줘")
        assertThat(chat(withText.chatId).title).isEqualTo("에서 정한 일정 알려줘")
        assertThat(chat(withText.chatId).titleSource).isEqualTo(AgentChatTitleSource.QUESTION)

        val chipOnly = fixtures.liveTurn(ScopeRefKind.NOTE, message = "@[9월 킥오프](noteId:0HZX2K7M9Q4AC)")
        assertThat(chat(chipOnly.chatId).title).isEqualTo(AgentChat.DEFAULT_TITLE)
        assertThat(chat(chipOnly.chatId).titleSource).isEqualTo(AgentChatTitleSource.DEFAULT)
    }

    @Test
    fun `첫 질문을 세우면 답을 기다리지 않고 AI 제목을 한 번 받아 적용하고 정렬 시각은 그대로다`() {
        val t = fixtures.liveTurn(message = "@[출시](projectId:0HZX2K7M9Q4AD) 배포 게이트 언제 켜?")
        // 턴은 아직 돈다 — 답과 나란히 짓는다
        assertThat(requests(t.chatId)).isEqualTo(1)
        val before = updatedAt(t.chatId)

        aiTitle("배포 게이트 일정")
        drain()

        assertThat(chat(t.chatId).title).isEqualTo("배포 게이트 일정")
        assertThat(chat(t.chatId).titleSource).isEqualTo(AgentChatTitleSource.AI)
        assertThat(updatedAt(t.chatId)).isEqualTo(before)
        val sent = requireNotNull(MockServers.ai.takeRequest(1, TimeUnit.SECONDS))
        assertThat(sent.path).isEqualTo("/internal/v1/agent-chats/titles")
        val body = objectMapper.readTree(sent.body.readUtf8())
        assertThat(body.propertyNames().asSequence().toSet()).containsExactlyInAnyOrder("question", "answer")
        assertThat(body["question"].asString()).isEqualTo("배포 게이트 언제 켜?")
        assertThat(body["answer"].asString()).isEmpty()
    }

    @Test
    fun `두 번째 질문은 AI 제목을 요청하지 않는다`() {
        val t = fixtures.liveTurn(message = "첫 질문")
        complete(t)
        complete(nextTurn(t, "두 번째 질문"))

        assertThat(requests(t.chatId)).isEqualTo(1)
    }

    @Test
    fun `첫 턴이 실패해도 요청은 이미 나갔고 다음 질문은 다시 요청하지 않는다`() {
        val t = fixtures.liveTurn(message = "첫 질문")
        assertThat(requests(t.chatId)).isEqualTo(1)
        settle.settle(
            t.chatId,
            t.turnId,
            Settler.STOP,
            SettleAgentChatTurnHandler.Forced.Failed(TurnFailureCode.UPSTREAM_ERROR),
        )

        complete(nextTurn(t, "다시 묻는 질문"))
        assertThat(requests(t.chatId)).isEqualTo(1)
    }

    @Test
    fun `범위 칩만 있는 질문은 요청하지 않고 본문이 있는 다음 질문으로 요청한다`() {
        val t = fixtures.liveTurn(ScopeRefKind.NOTE, message = "@[9월 킥오프](noteId:0HZX2K7M9Q4AC)")
        assertThat(requests(t.chatId)).isZero()
        complete(t)

        nextTurn(t, "그 회의 결론만")
        assertThat(requests(t.chatId)).isEqualTo(1)
    }

    @Test
    fun `첫 질문 전에 이름을 바꾼 대화는 요청하지 않는다`() {
        val f = fixtures.memberWithNote()
        val chatId = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)
        rename(f.userId, chatId, "내 이름")
        startTurn.start(f.userId, chatId, "첫 질문", emptyList())

        assertThat(requests(chatId)).isZero()
        assertThat(chat(chatId).title).isEqualTo("내 이름")
    }

    @Test
    fun `ai 가 422 로 거절하거나 실패하면 임시 제목이 그대로다`() {
        val rejected = fixtures.liveTurn(message = "거절될 질문")
        complete(rejected)
        MockServers.ai.enqueue(MockResponse().setResponseCode(422))
        drain()
        assertThat(chat(rejected.chatId).title).isEqualTo("거절될 질문")
        assertThat(chat(rejected.chatId).titleSource).isEqualTo(AgentChatTitleSource.QUESTION)

        val failed = fixtures.liveTurn(message = "실패할 질문")
        complete(failed)
        // 응답을 안 넣으면 목 서버가 503 이다. 소비자가 던지고 아웃박스 행은 재시도로 남는다
        drain()
        assertThat(chat(failed.chatId).title).isEqualTo("실패할 질문")
        assertThat(chat(failed.chatId).titleSource).isEqualTo(AgentChatTitleSource.QUESTION)
    }

    private val hints = mockk<UserEventHints>(relaxed = true)
    private val productEvents = mockk<ProductEvents>(relaxed = true)

    /** 실제 저장소에 포트만 갈아 끼운다. ai 를 기다리는 사이의 일을 포트 안에서 일으킨다. */
    private fun applying(port: AgentChatTitlePort) =
        ApplyAiAgentChatTitleService(agentChatRepository, messageRepository, port, transactions, hints, productEvents)

    private fun applyWhile(during: () -> Unit) = applying(
        object : AgentChatTitlePort {
            override fun generate(question: String, answer: String): String {
                during()
                return "AI 가 지은 제목"
            }
        },
    )

    private fun outcomes(): List<Any?> {
        val captured = mutableListOf<ProductEvent>()
        verify { productEvents.record(capture(captured)) }
        captured.forEach {
            assertThat(it.name).isEqualTo(ProductEventName.CHAT_TITLE_GENERATED)
            assertThat(it.workspaceId).isNotNull()
            assertThat(it.properties.keys).containsExactly("outcome")
        }
        return captured.map { it.properties["outcome"] }
    }

    @Test
    fun `ai 제목을 적용하면 applied 를 남기고 chats changed 를 낸다`() {
        val t = fixtures.liveTurn(message = "첫 질문")
        complete(t)

        applyWhile {}(t.chatId, t.turnId)

        assertThat(chat(t.chatId).title).isEqualTo("AI 가 지은 제목")
        assertThat(outcomes()).containsExactly("applied")
        verify(exactly = 1) { hints.publishAfterCommit(any()) }
    }

    @Test
    fun `ai 응답 전에 사용자가 이름을 바꾸면 AI 제목을 버리고 알림 없이 discarded 를 남긴다`() {
        val t = fixtures.liveTurn(message = "첫 질문")
        complete(t)

        applyWhile { rename(t.f.userId, t.chatId, "사람이 지은 이름") }(t.chatId, t.turnId)

        assertThat(chat(t.chatId).title).isEqualTo("사람이 지은 이름")
        assertThat(chat(t.chatId).titleSource).isEqualTo(AgentChatTitleSource.USER)
        verify(exactly = 0) { hints.publishAfterCommit(any()) }
        assertThat(outcomes()).containsExactly("discarded")
    }

    @Test
    fun `ai 응답 전에 대화가 지워지면 조용히 끝난다`() {
        val t = fixtures.liveTurn(message = "첫 질문")
        complete(t)

        applyWhile { transactions.executeWithoutResult { deleteChat(t.f.userId, t.chatId) } }(t.chatId, t.turnId)

        assertThat(agentChatRepository.findById(t.chatId)).isNull()
        verify(exactly = 0) { hints.publishAfterCommit(any()) }
        assertThat(outcomes()).containsExactly("discarded")
    }

    @Test
    fun `답이 끝난 뒤 재배달돼도 질문과 빈 답변으로 묻고 짓지 못하면 failed 를 남긴다`() {
        val t = fixtures.liveTurn(message = "도구만 쓰는 질문")
        complete(t)
        var asked: Pair<String, String>? = null

        applying(
            object : AgentChatTitlePort {
                override fun generate(question: String, answer: String): String? {
                    asked = question to answer
                    return null
                }
            },
        )(t.chatId, t.turnId)

        assertThat(asked).isEqualTo("도구만 쓰는 질문" to "")
        assertThat(chat(t.chatId).title).isEqualTo("도구만 쓰는 질문")
        assertThat(outcomes()).containsExactly("failed")
    }

    @Test
    fun `ai 에 닿지 않으면 던져 재배달에 맡기고 사건은 남기지 않는다`() {
        val t = fixtures.liveTurn(message = "첫 질문")
        complete(t)

        assertThatThrownBy { applyWhile { throw IllegalStateException("닿지 않음") }(t.chatId, t.turnId) }
            .isInstanceOf(IllegalStateException::class.java)

        assertThat(chat(t.chatId).titleSource).isEqualTo(AgentChatTitleSource.QUESTION)
        verify(exactly = 0) { productEvents.record(any()) }
    }

    @Test
    fun `이름 변경은 정렬 시각을 안 바꾸고 같은 이름이면 아무것도 안 바꾼다`() {
        val f = fixtures.memberWithNote()
        val chatId = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)
        val before = updatedAt(chatId)

        val result = rename(f.userId, chatId, "  새\n이름  ")
        assertThat(result.title).isEqualTo("새 이름")
        assertThat(result.titleSource).isEqualTo(AgentChatTitleSource.USER)
        assertThat(chat(chatId).title).isEqualTo("새 이름")
        assertThat(updatedAt(chatId)).isEqualTo(before)

        // 같은 이름은 no-op 이다
        jdbc.update("update agent_chats set title_source = 'QUESTION' where id = ?", chatId)
        rename(f.userId, chatId, "새 이름")
        assertThat(chat(chatId).titleSource).isEqualTo(AgentChatTitleSource.QUESTION)
    }

    @Test
    fun `100자를 넘는 옛 제목도 새 이름으로 바꿀 수 있다`() {
        val f = fixtures.memberWithNote()
        val chatId = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId, "가".repeat(150)).id)

        rename(f.userId, chatId, "짧은 이름")

        assertThat(chat(chatId).title).isEqualTo("짧은 이름")
    }

    @Test
    fun `남의 대화나 없는 대화의 이름을 바꾸면 404 다`() {
        val f = fixtures.memberWithNote()
        val chatId = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)
        val other = requireNotNull(fixtures.addMember(f.workspace).id)

        assertThatThrownBy { rename(other, chatId, "남의 이름") }.isInstanceOf(AgentChatNotFoundException::class.java)
        assertThatThrownBy { rename(f.userId, "0HZX2K7M9Q4ZZ", "없는 대화") }
            .isInstanceOf(AgentChatNotFoundException::class.java)
        assertThat(chat(chatId).title).isEqualTo(AgentChat.DEFAULT_TITLE)
    }
}
