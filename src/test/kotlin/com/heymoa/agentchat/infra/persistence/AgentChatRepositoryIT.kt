package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatMessageRepository
import com.heymoa.agentchat.application.AgentChatRepository
import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * 도메인 모델과 엔티티를 가른 뒤(APP-999)의 저장 동작이다. 모델은 영속 컨텍스트에 붙어 있지 않아 바꾼 값은 `save` 해야 반영된다.
 * 조건부 UPDATE 로 가는 턴·승인의 상태 전이는 [AgentChatPersistenceBehaviorIT] 가 지킨다.
 */
class AgentChatRepositoryIT(
    private val chats: AgentChatRepository,
    private val messages: AgentChatMessageRepository,
    private val turns: AgentChatTurnRepository,
    private val approvals: ToolApprovalRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `대화를 저장하면 식별자와 감사 시각이 채워진 모델을 돌려주고 넘긴 모델은 그대로다`() {
        val f = fixtures.memberWithNote()
        val unsaved = AgentChat.create(f.userId, f.workspaceId, "대화")

        val saved = chats.save(unsaved)

        assertThat(unsaved.id).isNull()
        assertThat(unsaved.createdAt).isEqualTo(Instant.EPOCH)
        assertThat(saved.id).hasSize(13)
        assertThat(saved.createdAt).isAfter(Instant.EPOCH)
        assertThat(requireNotNull(chats.findById(requireNotNull(saved.id))).title).isEqualTo("대화")
    }

    @Test
    fun `바꾼 제목은 저장해야 반영된다`() {
        val f = fixtures.memberWithNote()
        val chat = requireNotNull(chats.findById(requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)))
        val chatId = requireNotNull(chat.id)

        chat.titleFromFirstQuestion("첫 질문")
        assertThat(requireNotNull(chats.findById(chatId)).title).isEqualTo(AgentChat.DEFAULT_TITLE)

        chats.save(chat)
        assertThat(requireNotNull(chats.findById(chatId)).title).isEqualTo("첫 질문")
    }

    @Test
    fun `질문의 범위는 제목을 떼고 저장되어 그대로 되읽힌다`() {
        val note = ScopeRef(ScopeRefKind.NOTE, "0HZX2K7M9Q4AC", "저장 당시 제목")
        val (_, _, turnId) = fixtures.liveTurn("질문", listOf(note))

        val question = requireNotNull(messages.findUserMessageByTurnId(turnId))

        assertThat(question.id).hasSize(13)
        assertThat(question.scope).containsExactly(ScopeRef(ScopeRefKind.NOTE, "0HZX2K7M9Q4AC"))
        assertThat(question.refs).isNull()
        assertThat(question.createdAt).isAfter(Instant.EPOCH)
    }

    @Test
    fun `턴을 저장하면 실행 중으로 시작하고 생존 값은 비어 있다`() {
        val f = fixtures.memberWithNote()
        val chatId = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)
        val unsaved = AgentChatTurn.start(chatId)

        val saved = turns.save(unsaved)

        assertThat(unsaved.id).isNull()
        assertThat(saved.id).hasSize(13)
        assertThat(saved.status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        assertThat(saved.failureCode).isNull()
        assertThat(saved.heartbeatToken).isNull()
        assertThat(saved.updatedAt).isAfter(Instant.EPOCH)
    }

    @Test
    fun `승인은 확정한 뒤 저장해야 반영된다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        approvals.insertIfAbsent(
            ToolApproval.create(APPROVAL_ID, chatId, turnId, f.userId, "linear.create_issue", null, null),
        )
        val approval = requireNotNull(approvals.findById(APPROVAL_ID))
        val at = Instant.parse("2026-10-08T00:00:00Z")

        approval.resolve(ToolApprovalStatus.APPROVED, at)
        assertThat(requireNotNull(approvals.findById(APPROVAL_ID)).status).isEqualTo(ToolApprovalStatus.PENDING)

        val saved = approvals.save(approval)
        val stored = requireNotNull(approvals.findById(APPROVAL_ID))
        assertThat(saved.status).isEqualTo(ToolApprovalStatus.APPROVED)
        assertThat(stored.status).isEqualTo(ToolApprovalStatus.APPROVED)
        assertThat(stored.resolvedAt).isEqualTo(at)
        assertThat(stored.createdAt).isAfter(Instant.EPOCH)
    }

    @Test
    fun `TOOL 메시지는 도구 필드와 근거를 되읽을 수 있다`() {
        val (_, chatId, turnId) = fixtures.liveTurn()
        val target = ScopeRef(ScopeRefKind.PROJECT, "0HZX2K7M9Q4AD", "제목은 뗀다")

        val saved = messages.save(
            AgentChatMessage.createTool(
                chatId,
                turnId,
                "도구 실행 성공",
                "linear.search",
                "approved",
                "success",
                "https://x",
                listOf(target),
            ),
        )

        assertThat(saved.id).hasSize(13)
        assertThat(saved.toolName).isEqualTo("linear.search")
        assertThat(saved.refs).containsExactly(ScopeRef(ScopeRefKind.PROJECT, "0HZX2K7M9Q4AD"))
        assertThat(saved.scope).isNull()
    }

    companion object {
        private const val APPROVAL_ID = "0K9GVJT2C4AP7"
    }
}
