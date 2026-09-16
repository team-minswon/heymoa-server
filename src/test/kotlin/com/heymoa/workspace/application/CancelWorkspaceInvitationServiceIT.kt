package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class CancelWorkspaceInvitationServiceIT(
    private val cancelWorkspaceInvitationService: CancelWorkspaceInvitationService,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `ADMIN이 초대를 취소하면 상태가 CANCELED가 된다`() {
        val f = fixtures.pendingInvitation()

        val result = cancelWorkspaceInvitationService(f.workspaceId, f.invitationId, f.adminId)

        assertThat(result.status).isEqualTo(WorkspaceInvitationStatus.CANCELED)
        assertThat(requireNotNull(workspaceInvitationRepository.findById(f.invitationId)).status)
            .isEqualTo(WorkspaceInvitationStatus.CANCELED)
    }

    @Test
    fun `ADMIN이 아니면 초대를 취소할 수 없다`() {
        val f = fixtures.pendingInvitation()
        val memberId = requireNotNull(fixtures.addMember(f.workspace, "일반멤버", WorkspaceMemberRole.MEMBER).id)

        assertThatThrownBy { cancelWorkspaceInvitationService(f.workspaceId, f.invitationId, memberId) }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)
    }

    @Test
    fun `없는 초대는 취소할 수 없다`() {
        val f = fixtures.pendingInvitation()

        assertThatThrownBy { cancelWorkspaceInvitationService(f.workspaceId, "01KZZZZZZZZZZ", f.adminId) }
            .isInstanceOf(InvitationNotFoundException::class.java)
    }

    @Test
    fun `다른 워크스페이스의 초대는 찾을 수 없다`() {
        val f = fixtures.pendingInvitation()
        val otherWorkspace = fixtures.workspace("다른팀")
        val otherWorkspaceId = requireNotNull(otherWorkspace.id)
        val otherAdminId = requireNotNull(fixtures.addMember(otherWorkspace, "다른관리자", WorkspaceMemberRole.ADMIN).id)

        // requireAdmin(otherWorkspace)는 통과하지만 초대는 f.workspace 소속이라 찾지 못한다
        assertThatThrownBy { cancelWorkspaceInvitationService(otherWorkspaceId, f.invitationId, otherAdminId) }
            .isInstanceOf(InvitationNotFoundException::class.java)
    }

    @Test
    fun `PENDING이 아닌 초대는 취소할 수 없다`() {
        val f = fixtures.pendingInvitation()
        requireNotNull(workspaceInvitationRepository.findById(f.invitationId)).also {
            it.decline()
            workspaceInvitationRepository.save(it)
        }

        assertThatThrownBy { cancelWorkspaceInvitationService(f.workspaceId, f.invitationId, f.adminId) }
            .isInstanceOf(InvitationNotPendingException::class.java)
    }

    @Test
    fun `만료된 초대는 취소하면 409가 나고 EXPIRED 전이가 남는다`() {
        val f = fixtures.pendingInvitation(expiresAt = Instant.now().minus(Duration.ofHours(1)))

        assertThatThrownBy { cancelWorkspaceInvitationService(f.workspaceId, f.invitationId, f.adminId) }
            .isInstanceOf(InvitationExpiredException::class.java)
        assertThat(requireNotNull(workspaceInvitationRepository.findById(f.invitationId)).status)
            .isEqualTo(WorkspaceInvitationStatus.EXPIRED)
    }
}
