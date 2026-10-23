package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.auth.application.WithdrawAccountService
import com.heymoa.shared.domain.AiDeletionOutboxEvent
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.AgentChatStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.fixture.TurnStreams
import com.heymoa.support.outbox.OutboxDrain
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.DeleteWorkspaceService
import com.heymoa.workspace.application.LeaveWorkspaceService
import com.heymoa.workspace.application.RemoveWorkspaceMemberService
import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/**
 * 대화를 지우는 길이 하나인지(APP-1415) — 나가기·추방·탈퇴·워크스페이스 삭제가 모두 [AgentChatDeletionHandler] 를 지나 하위 행·
 * `CHAT_DELETED`·도는 턴 취소를 같게 하고, 떠나는 것과 겹친 쓰기는 떠난 사람 몫의 대화를 남기지 않는다.
 */
class AgentChatMembershipDeletionIT(
    private val leave: LeaveWorkspaceService,
    private val remove: RemoveWorkspaceMemberService,
    private val withdraw: WithdrawAccountService,
    private val deleteWorkspace: DeleteWorkspaceService,
    private val createChat: CreateAgentChatService,
    private val startTurn: StartAgentChatTurnHandler,
    private val settle: SettleAgentChatTurnHandler,
    private val onMembershipEnded: DeleteAgentChatsOnMembershipEnded,
    private val chats: AgentChatStore,
    private val outboxEvents: OutboxEventStore,
    private val streams: TurnStreams,
    private val drain: OutboxDrain,
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    /** 관리자 한 명이 있는 워크스페이스에 [member] 가 MEMBER 로 있고, 그 사람의 대화에 답이 도는 중이다. */
    private class Team(
        val workspace: Workspace,
        val admin: User,
        val member: User,
        val chatId: String,
        val turnId: String,
    ) {
        val workspaceId get() = requireNotNull(workspace.id)
        val adminId get() = requireNotNull(admin.id)
        val memberId get() = requireNotNull(member.id)
    }

    private fun team(): Team {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val member = fixtures.addMember(f.workspace)
        val chatId = chatOf(member, f.workspace)
        return Team(f.workspace, f.user, member, chatId, startTurn.start(member.id!!, chatId, "질문", emptyList()))
    }

    private fun chatOf(user: User, workspace: Workspace): String =
        requireNotNull(fixtures.agentChat(requireNotNull(user.id), requireNotNull(workspace.id)).id)

    @Test
    fun `나가면 그 워크스페이스의 내 대화만 지우고 ai 에 알리고 도는 턴을 멈춘다`() {
        val t = team()
        val elsewhere = fixtures.workspace("다른 팀").also { fixtures.member(it, t.member) }
        val mineElsewhere = chatOf(t.member, elsewhere)
        val adminChat = chatOf(t.admin, t.workspace)

        leave(t.workspaceId, t.memberId, t.workspace.name)

        assertThat(chats.findByIdOrNull(t.chatId)).isNull()
        assertThat(count("SELECT count(*) FROM agent_chat_turns WHERE chat_id = ?", t.chatId)).isZero()
        assertThat(listOf(mineElsewhere, adminChat).map(chats::findByIdOrNull)).doesNotContainNull()
        assertThat(chatDeletedNotices()).containsExactly(t.chatId)
        assertThat(streams.cancelRequested(t.turnId)).isTrue()
    }

    @Test
    fun `내보내진 멤버의 그 워크스페이스 대화를 지운다`() {
        val t = team()

        remove(t.workspaceId, t.adminId, t.memberId)

        assertThat(chats.findByIdOrNull(t.chatId)).isNull()
        assertThat(chatDeletedNotices()).containsExactly(t.chatId)
        assertThat(streams.cancelRequested(t.turnId)).isTrue()
    }

    /** 다시 초대받아 들어와도 옛 대화가 다시 보이지 않는다 — 지웠기 때문이다. 같은 이탈을 두 번 받아도 한 번만 지운다. */
    @Test
    fun `같은 이탈을 다시 받아도 아무것도 더 하지 않는다`() {
        val t = team()

        leave(t.workspaceId, t.memberId, t.workspace.name)
        TransactionTemplate(transactionManager).executeWithoutResult {
            onMembershipEnded.on(
                WorkspaceMembershipEndedEvent(t.workspaceId, t.memberId, WorkspaceMembershipEndedEvent.Cause.LEAVE),
            )
        }

        assertThat(chatDeletedNotices()).containsExactly(t.chatId)
    }

    /** 답이 도는 중에 나갔다. 뒤늦게 온 정산은 굳힐 턴도 쓸 대화도 없어 조용히 끝난다. */
    @Test
    fun `나가기와 겹친 정산은 아무것도 안 쓴다`() {
        val t = team()

        commitBehind(
            transactionManager,
            held = { leave(t.workspaceId, t.memberId, t.workspace.name) },
            blocked = {
                assertThat(
                    settle.settle(t.chatId, t.turnId, Settler.SEND, Forced.Failed(TurnFailureCode.INTERNAL_ERROR)),
                ).isFalse()
            },
        )

        assertThat(count("SELECT count(*) FROM agent_chat_messages WHERE chat_id = ?", t.chatId)).isZero()
    }

    /** 내보내기 직전에 시작한 대화 만들기. 멤버 행을 잠그지 않으면 떠난 사람의 대화가 정리를 비껴가 남는다. */
    @Test
    fun `내보내기와 겹친 대화 만들기는 404 로 끝나고 대화를 남기지 않는다`() {
        val t = team()

        commitBehind(
            transactionManager,
            held = { remove(t.workspaceId, t.adminId, t.memberId) },
            blocked = {
                assertThrows<WorkspaceNotFoundException> {
                    createChat(t.memberId, t.workspaceId, CreateAgentChatCommand(null))
                }
            },
        )

        assertThat(count("SELECT count(*) FROM agent_chats WHERE user_id = ?", t.memberId)).isZero()
    }

    /**
     * 탈퇴 요청 트랜잭션이 나가는 워크스페이스의 대화를 그 자리에서 지우고, 정리(USER_DELETED)가 그 전에 떠난 워크스페이스에 남은
     * 대화를 같은 길로 지운다.
     */
    @Test
    fun `탈퇴는 나가는 워크스페이스의 대화를 바로 지우고 남은 대화는 정리가 지운다`() {
        val t = team()
        val leftBefore = chatOf(t.member, fixtures.workspace("예전에 나간 팀"))

        withdraw(WithdrawAccountService.Command(t.memberId, "회원 탈퇴", emptyMap(), null, null))

        assertThat(chats.findByIdOrNull(t.chatId)).isNull()
        assertThat(streams.cancelRequested(t.turnId)).isTrue()
        assertThat(chats.findByIdOrNull(leftBefore)).isNotNull

        drain()

        assertThat(count("SELECT count(*) FROM agent_chats WHERE user_id = ?", t.memberId)).isZero()
        assertThat(chatDeletedNotices()).containsExactlyInAnyOrder(t.chatId, leftBefore)
    }

    /** 삭제 시작은 대화를 건드리지 않고(멤버가 없어 아무도 못 연다), 마지막 걸음이 같은 길로 지우며 도는 턴을 멈춘다. */
    @Test
    fun `워크스페이스를 지우면 마지막 걸음이 도는 턴까지 같은 길로 지운다`() {
        val t = team()

        deleteWorkspace(t.adminId, t.workspaceId, t.workspace.name)
        assertThat(chats.findByIdOrNull(t.chatId)).isNotNull
        drain()

        assertThat(chats.findByIdOrNull(t.chatId)).isNull()
        assertThat(chatDeletedNotices()).containsExactly(t.chatId)
        assertThat(streams.cancelRequested(t.turnId)).isTrue()
    }

    private fun chatDeletedNotices(): List<String> = outboxEvents.findAll()
        .filter { it.eventType == AiDeletionOutboxEvent.CHAT_DELETED.name }
        .map { it.aggregateId }

    private fun count(sql: String, id: String): Int = requireNotNull(jdbc.queryForObject(sql, Int::class.java, id))
}
