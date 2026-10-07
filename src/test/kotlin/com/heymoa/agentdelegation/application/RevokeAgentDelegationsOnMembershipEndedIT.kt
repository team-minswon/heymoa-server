package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.agentdelegation.infra.persistence.AgentDelegationJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.LeaveWorkspaceService
import com.heymoa.workspace.application.RemoveWorkspaceMemberService
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class RevokeAgentDelegationsOnMembershipEndedIT(
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val revokeAgentDelegationService: RevokeAgentDelegationService,
    private val resolveAgentDelegationHandler: ResolveAgentDelegationHandler,
    private val removeWorkspaceMemberService: RemoveWorkspaceMemberService,
    private val leaveWorkspaceService: LeaveWorkspaceService,
    private val delegationJpaRepository: AgentDelegationJpaRepository,
    private val transactionManager: PlatformTransactionManager,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `내보내면 그 사람이 그 워크스페이스에 맡긴 위임이 회수된다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")

        removeWorkspaceMemberService(workspace.id!!, requireNotNull(admin.id), member.id!!)

        assertThat(resolveAgentDelegationHandler.resolve(created.token, Instant.now())).isNull()
        assertThat(reasonOf(created.delegation.delegationId)).isEqualTo(AgentDelegationRevokeReason.MEMBERSHIP_ENDED)
    }

    @Test
    fun `스스로 나가도 회수된다`() {
        val workspace = fixtures.workspace()
        fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")

        leaveWorkspaceService(workspace.id!!, member.id!!)

        assertThat(resolveAgentDelegationHandler.resolve(created.token, Instant.now())).isNull()
    }

    @Test
    fun `같은 사람이 다른 워크스페이스에 맡긴 위임은 남는다`() {
        val left = fixtures.workspace()
        val other = fixtures.workspace()
        fixtures.addMember(left, role = WorkspaceMemberRole.ADMIN)
        val member = fixtures.addMember(left)
        fixtures.member(other, member, WorkspaceMemberRole.MEMBER)
        val kept = createAgentDelegationService(requireNotNull(member.id), requireNotNull(other.id), "노트북")
        createAgentDelegationService(member.id!!, requireNotNull(left.id), "노트북")

        leaveWorkspaceService(left.id!!, member.id!!)

        assertThat(resolveAgentDelegationHandler.resolve(kept.token, Instant.now())).isNotNull()
    }

    @Test
    fun `본인이 먼저 회수한 위임은 떠나도 본인 회수로 남는다`() {
        val workspace = fixtures.workspace()
        fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")
        revokeAgentDelegationService(member.id!!, created.delegation.delegationId)

        leaveWorkspaceService(workspace.id!!, member.id!!)

        assertThat(reasonOf(created.delegation.delegationId)).isEqualTo(AgentDelegationRevokeReason.USER)
    }

    /** 본인 회수가 커밋되기 전에 떠나기가 들어오면, 떠나기의 회수는 그 뒤에 줄 서서 처음 사유를 덮지 않아야 한다. */
    @Test
    fun `본인 회수와 떠나기가 겹쳐도 먼저 남은 사유가 지워지지 않는다`() {
        val workspace = fixtures.workspace()
        fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")

        commitBehind(
            transactionManager,
            held = { revokeAgentDelegationService(member.id!!, created.delegation.delegationId) },
            blocked = { leaveWorkspaceService(workspace.id!!, member.id!!) },
        )

        assertThat(reasonOf(created.delegation.delegationId)).isEqualTo(AgentDelegationRevokeReason.USER)
    }

    /** 동기 리스너다 — 같은 트랜잭션에서 회수되고, 그 트랜잭션이 롤백되면 회수도 되돌려진다. 커밋 뒤 리스너면 첫 단언이 깨진다. */
    @Test
    fun `내보내기를 감싼 트랜잭션이 롤백되면 위임 회수도 함께 되돌려진다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")
        val delegationId = created.delegation.delegationId

        TransactionTemplate(transactionManager).execute { status ->
            removeWorkspaceMemberService(workspace.id!!, requireNotNull(admin.id), member.id!!)
            assertThat(reasonOf(delegationId)).isEqualTo(AgentDelegationRevokeReason.MEMBERSHIP_ENDED)
            status.setRollbackOnly()
        }

        assertThat(reasonOf(delegationId)).isNull()
        assertThat(resolveAgentDelegationHandler.resolve(created.token, Instant.now())).isNotNull()
    }

    private fun reasonOf(delegationId: String) =
        requireNotNull(delegationJpaRepository.findByIdOrNull(delegationId)).revokeReason
}
