package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.InvitationAccessDeniedException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class DeclineWorkspaceInvitationServiceIT(
    private val declineWorkspaceInvitationService: DeclineWorkspaceInvitationService,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `초대를 거절하면 상태가 DECLINED가 된다`() {
        val f = fixture()

        val result = declineWorkspaceInvitationService(f.invitationId, f.inviteeId)

        assertThat(result.status).isEqualTo(WorkspaceInvitationStatus.DECLINED)
        val invitation = requireNotNull(workspaceInvitationRepository.findById(f.invitationId))
        assertThat(invitation.status).isEqualTo(WorkspaceInvitationStatus.DECLINED)
        assertThat(workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(f.workspaceId, f.inviteeId)).isNull()
    }

    @Test
    fun `없는 초대를 거절하면 InvitationNotFoundException`() {
        fixture()

        assertThatThrownBy { declineWorkspaceInvitationService("01KZZZZZZZZZZ", "01KUSERZZZZZZ") }
            .isInstanceOf(InvitationNotFoundException::class.java)
    }

    @Test
    fun `invitee가 아닌 사용자는 거절할 수 없다`() {
        val f = fixture()
        val outsiderId = requireNotNull(fixtures.user(f.workspace, "제3자").id)

        assertThatThrownBy { declineWorkspaceInvitationService(f.invitationId, outsiderId) }
            .isInstanceOf(InvitationAccessDeniedException::class.java)
    }

    @Test
    fun `PENDING이 아닌 초대는 거절할 수 없다`() {
        val f = fixture()
        requireNotNull(workspaceInvitationRepository.findById(f.invitationId)).also {
            it.cancel()
            workspaceInvitationRepository.save(it)
        }

        assertThatThrownBy { declineWorkspaceInvitationService(f.invitationId, f.inviteeId) }
            .isInstanceOf(InvitationNotPendingException::class.java)
    }

    private fun fixture(): Fixture {
        val workspace = fixtures.workspace("초대하는팀")
        val workspaceId = requireNotNull(workspace.id)
        val adminId = requireNotNull(fixtures.addMember(workspace, "관리자", WorkspaceMemberRole.ADMIN).id)
        val inviteeId = requireNotNull(fixtures.user(workspace, "피초대자").id)
        val invitationId = requireNotNull(
            workspaceInvitationRepository.save(
                WorkspaceInvitation.create(workspaceId, adminId, inviteeId, WorkspaceMemberRole.MEMBER),
            ).id,
        )
        return Fixture(workspace, inviteeId, invitationId)
    }

    private data class Fixture(val workspace: Workspace, val inviteeId: String, val invitationId: String) {
        val workspaceId: String get() = requireNotNull(workspace.id)
    }
}
