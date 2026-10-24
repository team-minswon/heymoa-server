package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.project.application.DeleteProjectService
import com.heymoa.shared.domain.AiDeletionOutboxEvent
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.AgentChatStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.fixture.TurnStreams
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import java.time.Instant

/**
 * 대화 삭제(APP-1409) — 사람이 지울 때와 노트를 지울 때. 「딸린 대화」의 정의와 도는 턴과 겹칠 때의 펜스를 본다.
 */
class AgentChatDeletionIT(
    private val deleteChat: DeleteAgentChatService,
    private val deleteNote: DeleteNoteService,
    private val deleteProject: DeleteProjectService,
    private val startTurn: StartAgentChatTurnHandler,
    private val settle: SettleAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val chats: AgentChatStore,
    private val outboxEvents: OutboxEventStore,
    private val streams: TurnStreams,
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Test
    fun `내 대화를 지우면 메시지·턴이 함께 사라지고 ai 에 CHAT_DELETED 를 남기고 도는 턴을 멈춘다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()

        deleteChat(f.userId, chatId)

        assertThat(chats.findByIdOrNull(chatId)).isNull()
        assertThat(turnRepository.findById(turnId)).isNull()
        assertThat(count("SELECT count(*) FROM agent_chat_messages WHERE chat_id = ?", chatId)).isZero()
        assertThat(chatDeletedNotices()).containsExactly(chatId)
        assertThat(streams.cancelRequested(turnId)).isTrue()
    }

    @Test
    fun `남의 대화와 이미 지운 대화는 404 다`() {
        val (f, chatId, _) = fixtures.liveTurn()
        val stranger = fixtures.memberWithNote()

        assertThrows<AgentChatNotFoundException> { deleteChat(stranger.userId, chatId) }
        assertThat(chats.findByIdOrNull(chatId)).isNotNull

        deleteChat(f.userId, chatId)
        assertThrows<AgentChatNotFoundException> { deleteChat(f.userId, chatId) }
        assertThat(chatDeletedNotices()).containsExactly(chatId)
    }

    @Test
    fun `노트를 지우면 모든 질문이 그 노트만 본 대화는 지우고 다른 범위도 본 대화는 남긴다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val other = requireNotNull(fixtures.note(f.project, "다른 회의").id)
        val note = ScopeRef(ScopeRefKind.NOTE, f.noteId)
        val otherNote = ScopeRef(ScopeRefKind.NOTE, other)

        val onlyThis = chatWithTurns(f.userId, f.workspaceId, listOf(note), listOf(note))
        val movedOn = chatWithTurns(f.userId, f.workspaceId, listOf(note), listOf(otherNote))
        val together = chatWithTurns(f.userId, f.workspaceId, listOf(note, otherNote))
        val unscoped = chatWithTurns(f.userId, f.workspaceId, emptyList())
        val untouched = chatWithTurns(f.userId, f.workspaceId, listOf(otherNote))
        val empty = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)

        deleteNote(f.userId, f.noteId)

        assertThat(chats.findByIdOrNull(onlyThis)).isNull()
        assertThat(
            listOf(movedOn, together, unscoped, untouched, empty).map(chats::findByIdOrNull),
        ).doesNotContainNull()
        assertThat(chatDeletedNotices()).containsExactly(onlyThis)
    }

    @Test
    fun `프로젝트를 지우면 모든 질문이 그 프로젝트만 본 대화는 지우고 다른 범위도 본 대화는 남긴다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val emptyProject = requireNotNull(fixtures.project(f.workspace, "지울 프로젝트").id)
        val project = ScopeRef(ScopeRefKind.PROJECT, emptyProject)
        val otherProject = ScopeRef(ScopeRefKind.PROJECT, f.projectId)

        val onlyThis = chatWithTurns(f.userId, f.workspaceId, listOf(project), listOf(project))
        val movedOn = chatWithTurns(f.userId, f.workspaceId, listOf(project), listOf(otherProject))
        val unscoped = chatWithTurns(f.userId, f.workspaceId, emptyList())

        deleteProject(f.userId, f.workspaceId, emptyProject)

        assertThat(chats.findByIdOrNull(onlyThis)).isNull()
        assertThat(listOf(movedOn, unscoped).map(chats::findByIdOrNull)).doesNotContainNull()
        assertThat(chatDeletedNotices()).containsExactly(onlyThis)
    }

    /** 삭제 뒤에 줄 선 질문이 FK 위반 500 이 아니라 404 로 끝나고 행을 하나도 안 남긴다. */
    @Test
    fun `대화 삭제와 겹친 질문은 404 로 끝난다`() {
        val f = fixtures.memberWithNote()
        val chatId = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)

        commitBehind(
            transactionManager,
            held = { deleteChat(f.userId, chatId) },
            blocked = {
                assertThrows<AgentChatNotFoundException> { startTurn.start(f.userId, chatId, "질문", emptyList()) }
            },
        )

        assertThat(count("SELECT count(*) FROM agent_chat_turns WHERE chat_id = ?", chatId)).isZero()
    }

    /** 답이 도는 중에 지운 대화. 뒤늦게 온 정산은 굳힐 턴도 쓸 대화도 없어 조용히 끝난다. */
    @Test
    fun `대화 삭제와 겹친 정산은 아무것도 안 쓴다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()

        commitBehind(
            transactionManager,
            held = { deleteChat(f.userId, chatId) },
            blocked = {
                assertThat(settle.settle(chatId, turnId, Settler.SEND, Forced.Failed(TurnFailureCode.INTERNAL_ERROR)))
                    .isFalse()
            },
        )

        assertThat(count("SELECT count(*) FROM agent_chat_messages WHERE chat_id = ?", chatId)).isZero()
    }

    /** 노트 삭제 직전에 들어온 그 노트 범위의 첫 질문. 커밋 전이라 못 보고 지나치면 그 노트만 본 대화가 남는다. */
    @Test
    fun `노트 삭제와 겹친 그 노트 범위의 첫 질문은 대화째 지운다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val chatId = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)

        commitBehind(
            transactionManager,
            held = { startTurn.start(f.userId, chatId, "질문", listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId))) },
            blocked = { deleteNote(f.userId, f.noteId) },
        )

        assertThat(chats.findByIdOrNull(chatId)).isNull()
        assertThat(chatDeletedNotices()).containsExactly(chatId)
    }

    /** [scopes] 마다 턴 하나를 세우고 굳힌다. */
    private fun chatWithTurns(userId: String, workspaceId: String, vararg scopes: List<ScopeRef>): String {
        val chatId = requireNotNull(fixtures.agentChat(userId, workspaceId).id)
        scopes.forEach { scope ->
            val turnId = startTurn.start(userId, chatId, "질문", scope)
            turnRepository.settle(turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())
        }
        return chatId
    }

    private fun chatDeletedNotices(): List<String> = outboxEvents.findAll()
        .filter { it.eventType == AiDeletionOutboxEvent.CHAT_DELETED.name }
        .map { it.aggregateId }

    private fun count(sql: String, id: String): Int = requireNotNull(jdbc.queryForObject(sql, Int::class.java, id))
}
