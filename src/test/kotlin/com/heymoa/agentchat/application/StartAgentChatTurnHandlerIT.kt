package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.AgentChatMessageStore
import com.heymoa.support.fixture.AgentChatStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.data.repository.findByIdOrNull
import java.time.Instant

class StartAgentChatTurnHandlerIT(
    private val handler: StartAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val agentChatStore: AgentChatStore,
    private val agentChatMessageStore: AgentChatMessageStore,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {

    private fun newChat(f: MemberWithNote): String = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)

    private fun chatOf(chatId: String) = requireNotNull(agentChatStore.findByIdOrNull(chatId))

    private fun messagesOf(chatId: String) = agentChatMessageStore.findAll()
        .filter { it.chatId == chatId }
        .sortedWith(compareBy({ it.createdAt }, { it.id }))

    private fun settle(turnId: String) {
        turnRepository.settle(turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())
    }

    @Test
    fun `턴 행과 질문 행이 함께 생긴다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)

        val started = handler.start(f.userId, chatId, "질문", emptyList())

        assertThat(turnRepository.findById(started)?.status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        val message = messagesOf(chatId).single()
        assertThat(message.role).isEqualTo(AgentChatMessageRole.USER)
        assertThat(message.content).isEqualTo("질문")
        assertThat(message.turnId).isEqualTo(started)
    }

    @Test
    fun `이 턴에 붙인 범위가 질문 행에 함께 굳는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val scope = listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId, "9월 킥오프"))

        handler.start(f.userId, chatId, "질문", scope)

        assertThat(messagesOf(chatId).single().scope).containsExactly(ScopeRef(ScopeRefKind.NOTE, f.noteId, null))
    }

    @Test
    fun `도는 중에 또 보내면 409 이고 그 턴의 id 를 함께 준다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val first = handler.start(f.userId, chatId, "첫 질문", emptyList())

        val thrown = assertThrows<AgentChatTurnInProgressException> {
            handler.start(f.userId, chatId, "두 번째", emptyList())
        }

        assertThat(thrown.activeTurnId).isEqualTo(first)
    }

    @Test
    fun `409 일 때 두 번째 질문은 저장되지 않는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        handler.start(f.userId, chatId, "첫 질문", emptyList())

        assertThrows<AgentChatTurnInProgressException> { handler.start(f.userId, chatId, "두 번째", emptyList()) }

        assertThat(messagesOf(chatId).map { it.content }).containsExactly("첫 질문")
    }

    @Test
    fun `앞 턴이 끝났으면 다음 질문이 통과한다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        settle(handler.start(f.userId, chatId, "첫 질문", emptyList()))

        val second = handler.start(f.userId, chatId, "두 번째", emptyList())

        assertThat(turnRepository.findLiveByChatId(chatId)?.id).isEqualTo(second)
    }

    @Test
    fun `첫 질문이 대화 제목이 된다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)

        handler.start(f.userId, chatId, "이번 분기 목표가 뭐였지", emptyList())

        assertThat(chatOf(chatId).title).isEqualTo("이번 분기 목표가 뭐였지")
    }

    @Test
    fun `이미 굳은 턴은 되돌리기가 지우지 않는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = handler.start(f.userId, chatId, "질문", emptyList())
        turnRepository.settle(turnId, AgentChatTurnStatus.CANCELLED, null, Instant.now())

        handler.discard(turnId)

        assertThat(turnRepository.findById(turnId)?.status).isEqualTo(AgentChatTurnStatus.CANCELLED)
        assertThat(messagesOf(chatId)).hasSize(1)
    }

    @Test
    fun `직접 지은 제목은 첫 질문이 안 덮는다`() {
        val f = fixtures.memberWithNote()
        val chatId = requireNotNull(
            fixtures.agentChat(f.userId, f.workspaceId, "내가 정한 제목").id,
        )

        handler.start(f.userId, chatId, "첫 질문", emptyList())

        assertThat(chatOf(chatId).title).isEqualTo("내가 정한 제목")
    }
}
