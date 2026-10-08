package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class GetWorkspaceAgentDelegationsServiceIT(
    private val getWorkspaceAgentDelegationsService: GetWorkspaceAgentDelegationsService,
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val revokeAgentDelegationService: RevokeAgentDelegationService,
    private val jdbcTemplate: JdbcTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    /** 만료는 시계를 돌릴 수 없어 만료 시각을 지난 값으로 바꿔 만든다 — 판정 대상은 만료 시각이다. */
    @Test
    fun `ADMIN 의 목록에 그 워크스페이스의 살아 있는 위임만 맡긴 사람과 함께 최근 것부터 나온다`() {
        val workspace = fixtures.workspace()
        val workspaceId = requireNotNull(workspace.id)
        val adminId = requireNotNull(fixtures.addMember(workspace, name = "관리자", role = WorkspaceMemberRole.ADMIN).id)
        val member = fixtures.addMember(workspace, name = "팀원")
        val memberId = requireNotNull(member.id)
        val personal = createAgentDelegationService(memberId, workspaceId, "노트북").delegation.delegationId
        val viaOAuth = requireNotNull(fixtures.oauthDelegation(memberId, workspaceId, name = "Claude Code").id)
        val revoked = createAgentDelegationService(memberId, workspaceId, "회수").delegation.delegationId
        revokeAgentDelegationService(memberId, revoked)
        val expired = createAgentDelegationService(memberId, workspaceId, "만료").delegation.delegationId
        jdbcTemplate.update(
            "update agent_delegations set expires_at = now() - interval '1 minute' where id = ?",
            expired,
        )
        val other = fixtures.workspace(name = "다른 팀")
        fixtures.member(other, member)
        createAgentDelegationService(memberId, requireNotNull(other.id), "다른 팀 노트북")

        val listed = getWorkspaceAgentDelegationsService(adminId, workspaceId)

        assertThat(listed.map { it.delegationId }).containsExactly(viaOAuth, personal)
        assertThat(listed.map { it.credentialKind })
            .containsExactly(AgentCredentialKind.OAUTH, AgentCredentialKind.PERSONAL_TOKEN)
        assertThat(listed.map { it.name }).containsExactly("Claude Code", "노트북")
        assertThat(listed).allSatisfy {
            assertThat(it.userId).isEqualTo(memberId)
            assertThat(it.userName).isEqualTo("팀원")
        }
    }

    @Test
    fun `MEMBER 는 볼 수 없고 멤버가 아니면 워크스페이스를 찾을 수 없다`() {
        val workspace = fixtures.workspace()
        val workspaceId = requireNotNull(workspace.id)
        val memberId = requireNotNull(fixtures.addMember(workspace).id)
        val outsiderId = requireNotNull(fixtures.user().id)

        assertThatThrownBy { getWorkspaceAgentDelegationsService(memberId, workspaceId) }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)
        assertThatThrownBy { getWorkspaceAgentDelegationsService(outsiderId, workspaceId) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }
}
