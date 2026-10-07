package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentAccessDisabledException
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.agentdelegation.infra.persistence.AgentDelegationJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.oauth.AgentOAuthTestClient
import com.heymoa.workspace.application.UpdateWorkspaceService
import com.heymoa.workspace.application.dto.UpdateWorkspaceCommand
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import org.springframework.transaction.PlatformTransactionManager

class ChangeWorkspaceAgentAccessServiceIT(
    private val changeWorkspaceAgentAccessService: ChangeWorkspaceAgentAccessService,
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val approveAgentOAuthConsentService: ApproveAgentOAuthConsentService,
    private val updateWorkspaceService: UpdateWorkspaceService,
    private val delegations: AgentDelegationJpaRepository,
    private val workspaces: WorkspaceJpaRepository,
    private val oauth: AgentOAuthTestClient,
    private val transactionManager: PlatformTransactionManager,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `끄면 누가 맡겼든 개인 토큰과 OAuth 위임이 모두 회수되고 다른 워크스페이스의 위임은 남는다`() {
        val workspace = fixtures.workspace()
        val adminId = adminOf(workspace)
        val member = fixtures.addMember(workspace)
        val memberId = requireNotNull(member.id)
        val other = fixtures.workspace(name = "다른 팀")
        fixtures.member(other, member)
        val personal = createAgentDelegationService(memberId, requireNotNull(workspace.id), "노트북").delegation
        val adminOwn = createAgentDelegationService(adminId, requireNotNull(workspace.id), "관리자 노트북").delegation
        val viaOAuth = fixtures.oauthDelegation(memberId, requireNotNull(workspace.id))
        val elsewhere = createAgentDelegationService(memberId, requireNotNull(other.id), "다른 팀 노트북").delegation

        changeWorkspaceAgentAccessService(adminId, requireNotNull(workspace.id), false)

        listOf(personal.delegationId, adminOwn.delegationId, requireNotNull(viaOAuth.id)).forEach {
            val delegation = requireNotNull(delegations.findByIdOrNull(it))
            assertThat(delegation.revokedAt).isNotNull()
            assertThat(delegation.revokeReason).isEqualTo(AgentDelegationRevokeReason.AGENT_ACCESS_DISABLED)
        }
        assertThat(requireNotNull(delegations.findByIdOrNull(elsewhere.delegationId)).revokedAt).isNull()
        assertThat(allowedOf(workspace)).isFalse()
    }

    @Test
    fun `다시 켜도 회수된 위임은 회수된 채이고 켠 뒤에는 새로 맡길 수 있다`() {
        val workspace = fixtures.workspace()
        val adminId = adminOf(workspace)
        val workspaceId = requireNotNull(workspace.id)
        val before = createAgentDelegationService(adminId, workspaceId, "노트북").delegation
        changeWorkspaceAgentAccessService(adminId, workspaceId, false)

        changeWorkspaceAgentAccessService(adminId, workspaceId, true)
        val after = createAgentDelegationService(adminId, workspaceId, "새 노트북").delegation

        assertThat(requireNotNull(delegations.findByIdOrNull(before.delegationId)).revokeReason)
            .isEqualTo(AgentDelegationRevokeReason.AGENT_ACCESS_DISABLED)
        assertThat(requireNotNull(delegations.findByIdOrNull(after.delegationId)).revokedAt).isNull()
    }

    @Test
    fun `MEMBER 는 켜고 끌 수 없고 멤버가 아니면 워크스페이스를 찾을 수 없다`() {
        val workspace = fixtures.workspace()
        adminOf(workspace)
        val memberId = requireNotNull(fixtures.addMember(workspace).id)
        val outsiderId = requireNotNull(fixtures.user().id)

        assertThatThrownBy { changeWorkspaceAgentAccessService(memberId, requireNotNull(workspace.id), false) }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)
        assertThatThrownBy { changeWorkspaceAgentAccessService(outsiderId, requireNotNull(workspace.id), false) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
        assertThat(allowedOf(workspace)).isTrue()
    }

    /** 끄기가 워크스페이스를 잠근 채 커밋하기 전에 만들기를 들이민다. 만들기는 끈 값을 읽고 거절돼야 한다. */
    @Test
    fun `끄기가 워크스페이스를 잠근 동안 들어온 개인 토큰 만들기는 끈 뒤에 거절된다`() {
        val workspace = fixtures.workspace()
        val adminId = adminOf(workspace)
        val memberId = requireNotNull(fixtures.addMember(workspace).id)
        var rejected: Throwable? = null

        commitBehind(
            transactionManager,
            held = { changeWorkspaceAgentAccessService(adminId, requireNotNull(workspace.id), false) },
            blocked = {
                rejected = runCatching {
                    createAgentDelegationService(memberId, requireNotNull(workspace.id), "노트북")
                }.exceptionOrNull()
            },
        )

        assertThat(rejected).isInstanceOf(AgentAccessDisabledException::class.java)
        assertThat(unrevokedIn(workspace)).isEmpty()
    }

    @Test
    fun `끄기가 워크스페이스를 잠근 동안 들어온 OAuth 허락은 끈 뒤에 거절된다`() {
        val workspace = fixtures.workspace()
        val adminId = adminOf(workspace)
        val memberId = requireNotNull(fixtures.addMember(workspace).id)
        val state = oauth.pendingConsent(oauth.client().clientId, memberId)
        var rejected: Throwable? = null

        commitBehind(
            transactionManager,
            held = { changeWorkspaceAgentAccessService(adminId, requireNotNull(workspace.id), false) },
            blocked = {
                rejected = runCatching {
                    approveAgentOAuthConsentService(memberId, state, requireNotNull(workspace.id))
                }.exceptionOrNull()
            },
        )

        assertThat(rejected).isInstanceOf(AgentAccessDisabledException::class.java)
        assertThat(unrevokedIn(workspace)).isEmpty()
    }

    /** 반대 순서다. 만들기가 잠근 채 커밋하기 전에 끄기를 들이민다. 끄기는 방금 만든 위임까지 회수해야 한다. */
    @Test
    fun `만들기가 워크스페이스를 잠근 동안 들어온 끄기는 방금 만든 위임까지 회수한다`() {
        val workspace = fixtures.workspace()
        val adminId = adminOf(workspace)
        val memberId = requireNotNull(fixtures.addMember(workspace).id)

        commitBehind(
            transactionManager,
            held = { createAgentDelegationService(memberId, requireNotNull(workspace.id), "노트북") },
            blocked = { changeWorkspaceAgentAccessService(adminId, requireNotNull(workspace.id), false) },
        )

        val created = delegations.findAll().single { it.workspaceId == workspace.id }
        assertThat(created.revokeReason).isEqualTo(AgentDelegationRevokeReason.AGENT_ACCESS_DISABLED)
    }

    /**
     * 이름 수정은 행 전체를 다시 쓴다. 수정이 켜짐을 읽고 커밋하기 전에 끄기가 끝나면, 수정이 켜짐으로 덮어 다시 연다.
     * 수정이 잠근 채 커밋하기 전에 끄기를 들이민다 — 끄기는 수정 뒤에 돌고 꺼짐이 남아야 한다.
     */
    @Test
    fun `이름 수정과 끄기가 겹쳐도 꺼진 값이 남는다`() {
        val workspace = fixtures.workspace()
        val adminId = adminOf(workspace)
        val workspaceId = requireNotNull(workspace.id)

        commitBehind(
            transactionManager,
            held = { updateWorkspaceService(UpdateWorkspaceCommand(adminId, workspaceId, "새 이름", null)) },
            blocked = { changeWorkspaceAgentAccessService(adminId, workspaceId, false) },
        )

        val saved = requireNotNull(workspaces.findByIdOrNull(workspaceId))
        assertThat(saved.agentAccessAllowed).isFalse()
        assertThat(saved.name).isEqualTo("새 이름")
    }

    private fun adminOf(workspace: Workspace): String =
        requireNotNull(fixtures.addMember(workspace, name = "관리자", role = WorkspaceMemberRole.ADMIN).id)

    private fun allowedOf(workspace: Workspace) =
        requireNotNull(workspaces.findByIdOrNull(requireNotNull(workspace.id))).agentAccessAllowed

    private fun unrevokedIn(workspace: Workspace) =
        delegations.findAll().filter { it.workspaceId == workspace.id && it.revokedAt == null }
}
