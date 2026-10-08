package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentDelegationNotFoundException
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.agentdelegation.domain.AgentDelegationStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.AgentDelegationStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class RevokeWorkspaceAgentDelegationServiceIT(
    private val revokeWorkspaceAgentDelegationService: RevokeWorkspaceAgentDelegationService,
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val revokeAgentDelegationService: RevokeAgentDelegationService,
    private val getAgentDelegationsService: GetAgentDelegationsService,
    private val delegationStore: AgentDelegationStore,
    private val jdbcTemplate: JdbcTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `ADMIN 이 끊으면 사유 ADMIN 이 남고 맡긴 사람의 연결 목록에도 보인다`() {
        val workspace = fixtures.workspace()
        val adminId = adminOf(workspace)
        val memberId = requireNotNull(fixtures.addMember(workspace).id)
        val delegationId = delegate(memberId, workspace)

        revokeWorkspaceAgentDelegationService(adminId, requireNotNull(workspace.id), delegationId)

        val seen = getAgentDelegationsService(memberId).single { it.delegationId == delegationId }
        assertThat(seen.status).isEqualTo(AgentDelegationStatus.REVOKED)
        assertThat(seen.revokeReason).isEqualTo(AgentDelegationRevokeReason.ADMIN)
    }

    @Test
    fun `다른 워크스페이스의 위임은 없는 위임과 같고 그대로 남는다`() {
        val mine = fixtures.workspace()
        val adminId = adminOf(mine)
        val theirs = fixtures.workspace(name = "다른 팀")
        val delegationId = delegate(requireNotNull(fixtures.addMember(theirs).id), theirs)

        assertThatThrownBy { revokeWorkspaceAgentDelegationService(adminId, requireNotNull(mine.id), delegationId) }
            .isInstanceOf(AgentDelegationNotFoundException::class.java)
        assertThat(requireNotNull(delegationStore.findDelegationByIdOrNull(delegationId)).revokedAt).isNull()
    }

    @Test
    fun `이미 본인이 끊은 위임은 처음 사유가 그대로다`() {
        val workspace = fixtures.workspace()
        val adminId = adminOf(workspace)
        val memberId = requireNotNull(fixtures.addMember(workspace).id)
        val delegationId = delegate(memberId, workspace)
        revokeAgentDelegationService(memberId, delegationId)

        revokeWorkspaceAgentDelegationService(adminId, requireNotNull(workspace.id), delegationId)

        assertThat(requireNotNull(delegationStore.findDelegationByIdOrNull(delegationId)).revokeReason)
            .isEqualTo(AgentDelegationRevokeReason.USER)
    }

    /** 만료는 시계를 돌릴 수 없어 만료 시각을 지난 값으로 바꿔 만든다. 관리자 회수는 만료된 위임을 회수로 덮지 않는다. */
    @Test
    fun `만료된 위임은 끊지 않아 만료 상태가 그대로다`() {
        val workspace = fixtures.workspace()
        val adminId = adminOf(workspace)
        val delegationId = delegate(requireNotNull(fixtures.addMember(workspace).id), workspace)
        jdbcTemplate.update(
            "update agent_delegations set expires_at = now() - interval '1 minute' where id = ?",
            delegationId,
        )

        revokeWorkspaceAgentDelegationService(adminId, requireNotNull(workspace.id), delegationId)

        val stored = requireNotNull(delegationStore.findDelegationByIdOrNull(delegationId))
        assertThat(stored.revokedAt).isNull()
        assertThat(stored.revokeReason).isNull()
    }

    @Test
    fun `MEMBER 는 끊을 수 없다`() {
        val workspace = fixtures.workspace()
        val memberId = requireNotNull(fixtures.addMember(workspace).id)
        val otherId = requireNotNull(fixtures.addMember(workspace, name = "다른 팀원").id)
        val delegationId = delegate(otherId, workspace)

        assertThatThrownBy {
            revokeWorkspaceAgentDelegationService(memberId, requireNotNull(workspace.id), delegationId)
        }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)
        assertThat(requireNotNull(delegationStore.findDelegationByIdOrNull(delegationId)).revokedAt).isNull()
    }

    private fun adminOf(workspace: Workspace): String =
        requireNotNull(fixtures.addMember(workspace, name = "관리자", role = WorkspaceMemberRole.ADMIN).id)

    private fun delegate(userId: String, workspace: Workspace): String =
        createAgentDelegationService(userId, requireNotNull(workspace.id), "노트북").delegation.delegationId
}
