package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.AgentChatStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.ToolApprovalStore
import com.heymoa.support.fixture.WorkspaceMemberStore
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ToolApprovalResolutionHandlerIT(
    private val handler: ToolApprovalResolutionHandler,
    private val toolApprovalStore: ToolApprovalStore,
    private val turnRepository: AgentChatTurnRepository,
    private val startHandler: StartAgentChatTurnHandler,
    private val agentChatStore: AgentChatStore,
    private val memberJpaRepository: WorkspaceMemberStore,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `게이트를 통과하면 claim 과 턴 되돌리기가 함께 끝난다`() {
        val (f, chatId, turnId) = waitingApproval()

        val claimed = handler.validateAndClaim(f.userId, chatId, APPROVAL_ID, ToolApprovalDecision.APPROVED)

        assertThat(claimed.turnId).isEqualTo(turnId)
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.RESOLVING)
        assertThat(approval().decision).isEqualTo(ToolApprovalDecision.APPROVED)
        assertThat(approval().approvedForWrite).isTrue()
        assertThat(requireNotNull(turnRepository.findById(turnId)).status)
            .isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
    }

    @Test
    fun `거절을 고르면 decision 이 REJECTED 로 저장되고 쓰기를 허락하지 않는다`() {
        val (f, chatId, _) = waitingApproval()

        handler.validateAndClaim(f.userId, chatId, APPROVAL_ID, ToolApprovalDecision.REJECTED)

        assertThat(approval().status).isEqualTo(ToolApprovalStatus.RESOLVING)
        assertThat(approval().decision).isEqualTo(ToolApprovalDecision.REJECTED)
        assertThat(approval().approvedForWrite).isFalse()
    }

    @Test
    fun `그 턴의 USER 행에서 질문과 범위를 다시 읽는다`() {
        val f = fixtures.memberWithNote()
        val chatId = saveChat(f)
        val scope = listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId, null))
        val turnId = startHandler.start(f.userId, chatId, "배포 게이트를 만들어줘", scope)
        savePendingApproval(f.userId, chatId, turnId)
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())

        val claimed = handler.validateAndClaim(f.userId, chatId, APPROVAL_ID, ToolApprovalDecision.APPROVED)

        assertThat(claimed.message).isEqualTo("배포 게이트를 만들어줘")
        assertThat(claimed.scope.map { it.id }).containsExactly(f.noteId)
    }

    @Test
    fun `없는 승인과 이미 눌린 승인이 같은 404 다`() {
        val (f, chatId, _) = waitingApproval()

        assertThatThrownBy {
            handler.validateAndClaim(f.userId, chatId, "0000000000000", ToolApprovalDecision.APPROVED)
        }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        handler.validateAndClaim(f.userId, chatId, APPROVAL_ID, ToolApprovalDecision.APPROVED)
        assertThatThrownBy { handler.validateAndClaim(f.userId, chatId, APPROVAL_ID, ToolApprovalDecision.APPROVED) }
            .isInstanceOf(ApprovalNotFoundException::class.java)
    }

    @Test
    fun `승인 입력자가 아니면 403 이다`() {
        val (_, chatId, _) = waitingApproval()
        val other = fixtures.memberWithNote()

        assertThatThrownBy {
            handler.validateAndClaim(other.userId, chatId, APPROVAL_ID, ToolApprovalDecision.APPROVED)
        }
            .isInstanceOf(NotApprovalOwnerException::class.java)

        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `클릭 시점에 멤버가 아니면 거절된다`() {
        val (f, chatId, _) = waitingApproval()
        memberJpaRepository.deleteAll(memberJpaRepository.findAll().filter { it.userId == f.userId })

        assertThatThrownBy { handler.validateAndClaim(f.userId, chatId, APPROVAL_ID, ToolApprovalDecision.APPROVED) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)

        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `지금 도는 턴의 승인이 아니면 404 다`() {
        val (f, chatId, turnId) = waitingApproval()
        turnRepository.settle(turnId, AgentChatTurnStatus.CANCELLED, null, Instant.now())
        startHandler.start(f.userId, chatId, "다른 질문", emptyList())

        assertThatThrownBy { handler.validateAndClaim(f.userId, chatId, APPROVAL_ID, ToolApprovalDecision.APPROVED) }
            .isInstanceOf(ApprovalNotFoundException::class.java)
    }

    @Test
    fun `턴 없는 옛 승인도 404 다`() {
        val f = fixtures.memberWithNote()
        val chatId = saveChat(f)
        savePendingApproval(f.userId, chatId, turnId = null)

        assertThatThrownBy { handler.validateAndClaim(f.userId, chatId, APPROVAL_ID, ToolApprovalDecision.APPROVED) }
            .isInstanceOf(ApprovalNotFoundException::class.java)
    }

    @Test
    fun `턴이 승인 대기가 아니면 404 이고 claim 도 롤백된다`() {
        val f = fixtures.memberWithNote()
        val chatId = saveChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList())
        savePendingApproval(f.userId, chatId, turnId)

        assertThatThrownBy { handler.validateAndClaim(f.userId, chatId, APPROVAL_ID, ToolApprovalDecision.APPROVED) }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `오래된 승인도 그대로 눌린다`() {
        val (f, chatId, _) = waitingApproval()
        agentChatStore.flush()

        val claimed = handler.validateAndClaim(f.userId, chatId, APPROVAL_ID, ToolApprovalDecision.APPROVED)

        assertThat(claimed.turnId).isNotBlank()
    }

    @Test
    fun `더블 클릭에도 하나만 통과한다`() {
        val (f, chatId, _) = waitingApproval()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = (1..2).map {
                pool.submit(
                    Callable {
                        runCatching {
                            handler.validateAndClaim(f.userId, chatId, APPROVAL_ID, ToolApprovalDecision.APPROVED)
                        }
                    },
                )
            }.map { it.get(30, TimeUnit.SECONDS) }

            assertThat(results.count { it.isSuccess }).isEqualTo(1)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `되돌리면 승인과 턴이 함께 제자리로 간다`() {
        val (f, chatId, turnId) = waitingApproval()
        handler.validateAndClaim(f.userId, chatId, APPROVAL_ID, ToolApprovalDecision.APPROVED)

        handler.releaseClaim(APPROVAL_ID, turnId, f.userId, f.workspaceId)

        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
        assertThat(approval().decision).isNull()
        assertThat(requireNotNull(turnRepository.findById(turnId)).status)
            .isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
    }

    private fun waitingApproval(): Triple<MemberWithNote, String, String> {
        val f = fixtures.memberWithNote()
        val chatId = saveChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList())
        savePendingApproval(f.userId, chatId, turnId)
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())
        return Triple(f, chatId, turnId)
    }

    private fun saveChat(f: MemberWithNote): String = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)

    private fun savePendingApproval(userId: String, chatId: String, turnId: String?) {
        toolApprovalStore.saveAndFlush(
            ToolApproval.create(
                APPROVAL_ID,
                chatId,
                turnId,
                userId,
                "linear.create_issue",
                "이슈를 만듭니다",
                """{"title":"배포 게이트"}""",
            ),
        )
    }

    private fun approval(): ToolApproval = requireNotNull(toolApprovalStore.findByIdOrNull(APPROVAL_ID))

    @Test
    fun `승인 대기 중에 중지하면 그 대화에 새 질문을 보낼 수 있다`() {
        val (f, chatId, turnId) = waitingApproval()

        assertThat(turnRepository.settle(turnId, AgentChatTurnStatus.CANCELLED, null, Instant.now())).isTrue()

        val next = startHandler.start(f.userId, chatId, "다른 질문", emptyList())

        assertThat(next).isNotEqualTo(turnId)
        assertThatThrownBy { handler.validateAndClaim(f.userId, chatId, APPROVAL_ID, ToolApprovalDecision.APPROVED) }
            .isInstanceOf(ApprovalNotFoundException::class.java)
    }

    companion object {
        private const val APPROVAL_ID = "0K9GVJT2C4APM"
    }
}
