package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.AgentChatMessageJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.data.repository.findByIdOrNull
import java.time.Instant

/**
 * 턴 행과 질문 행은 **실행이 거부돼도 남는다** — 한 트랜잭션으로 먼저 들어간다.
 * 「무엇을 재시도하나」가 남아야 하기 때문이다.
 */
class StartAgentChatTurnHandlerIT(
    private val handler: StartAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val agentChatMessageJpaRepository: AgentChatMessageJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {

    /** 제목은 언제나 기본값으로 시작한다 — 첫 질문이 채운다. */
    private fun newChat(f: MemberWithNote): String = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)

    private fun chatOf(chatId: String) = requireNotNull(agentChatJpaRepository.findByIdOrNull(chatId))

    private fun messagesOf(chatId: String) = agentChatMessageJpaRepository.findAll()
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
        // 실패한 턴의 행이 어디 소속인지 알아야 화면을 그리고, 재시도가 앞 시도와 안 섞인다.
        assertThat(message.turnId).isEqualTo(started)
    }

    @Test
    fun `이 턴에 붙인 범위가 질문 행에 함께 굳는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val scope = listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId, "9월 킥오프"))

        handler.start(f.userId, chatId, "질문", scope)

        // 저장되는 scope 는 제목을 안 든다 — 읽을 때 재검증이 지금 제목으로 채운다.
        assertThat(messagesOf(chatId).single().scope).containsExactly(ScopeRef(ScopeRefKind.NOTE, f.noteId, null))
    }

    /**
     * 여기 오는 것이 **둘**이다. 앞 답이 끝나기 전에 던진 다음 질문, 그리고 응답을 못 받은
     * 전송의 재시도. 후자는 실패가 아니라 **이어받기 신호**다.
     */
    @Test
    fun `도는 중에 또 보내면 409 이고 그 턴의 id 를 함께 준다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val first = handler.start(f.userId, chatId, "첫 질문", emptyList())

        val thrown = assertThrows<AgentChatTurnInProgressException> {
            handler.start(f.userId, chatId, "두 번째", emptyList())
        }

        // 없으면 409 를 받은 화면이 곧바로 히스토리를 한 번 더 쳐서 같은 것을 알아낸다.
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

    /**
     * 자리가 없어 되돌리는 사이 중지 · 워치독이 턴을 굳혔으면 그 기록이 참이다. 지우면 성공한
     * 중지가 없던 일이 되고, 그 id 로 연 스트림은 「턴 없음」으로 끝난다.
     */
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

    /** 규칙은 `AgentChatTest` 가 본다. 여기서는 턴 시작이 덮지 않는 쪽(titleFromFirstQuestion)을 부르는지 본다. */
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
