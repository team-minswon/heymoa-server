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
    private val jdbcTemplate: org.springframework.jdbc.core.JdbcTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `ADMIN이 초대를 취소하면 상태가 CANCELED가 된다`() {
        val f = fixture()

        val result = cancelWorkspaceInvitationService(f.workspaceId, f.invitationId, f.adminId)

        assertThat(result.status).isEqualTo(WorkspaceInvitationStatus.CANCELED)
        assertThat(requireNotNull(workspaceInvitationRepository.findById(f.invitationId)).status)
            .isEqualTo(WorkspaceInvitationStatus.CANCELED)
    }

    @Test
    fun `ADMIN이 아니면 초대를 취소할 수 없다`() {
        val f = fixture()
        val memberId = requireNotNull(fixtures.addMember(f.workspace, "일반멤버", WorkspaceMemberRole.MEMBER).id)

        assertThatThrownBy { cancelWorkspaceInvitationService(f.workspaceId, f.invitationId, memberId) }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)
    }

    @Test
    fun `없는 초대는 취소할 수 없다`() {
        val f = fixture()

        assertThatThrownBy { cancelWorkspaceInvitationService(f.workspaceId, "01KZZZZZZZZZZ", f.adminId) }
            .isInstanceOf(InvitationNotFoundException::class.java)
    }

    @Test
    fun `다른 워크스페이스의 초대는 찾을 수 없다`() {
        val f = fixture()
        val otherWorkspace = fixtures.workspace("다른팀")
        val otherWorkspaceId = requireNotNull(otherWorkspace.id)
        val otherAdminId = requireNotNull(fixtures.addMember(otherWorkspace, "다른관리자", WorkspaceMemberRole.ADMIN).id)

        // requireAdmin(otherWorkspace)는 통과하지만 초대는 f.workspace 소속이라 찾지 못한다
        assertThatThrownBy { cancelWorkspaceInvitationService(otherWorkspaceId, f.invitationId, otherAdminId) }
            .isInstanceOf(InvitationNotFoundException::class.java)
    }

    @Test
    fun `PENDING이 아닌 초대는 취소할 수 없다`() {
        val f = fixture()
        requireNotNull(workspaceInvitationRepository.findById(f.invitationId)).also {
            it.decline()
            workspaceInvitationRepository.save(it)
        }

        assertThatThrownBy { cancelWorkspaceInvitationService(f.workspaceId, f.invitationId, f.adminId) }
            .isInstanceOf(InvitationNotPendingException::class.java)
    }

    @Test
    fun `만료된 초대는 취소하면 409가 나고 EXPIRED 전이가 남는다`() {
        val f = fixture()
        jdbcTemplate.update(
            "UPDATE workspace_invitations SET expires_at = now() - interval '1 hour' WHERE id = ?",
            f.invitationId,
        )

        assertThatThrownBy { cancelWorkspaceInvitationService(f.workspaceId, f.invitationId, f.adminId) }
            .isInstanceOf(InvitationExpiredException::class.java)
        assertThat(requireNotNull(workspaceInvitationRepository.findById(f.invitationId)).status)
            .isEqualTo(WorkspaceInvitationStatus.EXPIRED)
    }

    private fun fixture(): Fixture {
        val workspace = fixtures.workspace("초대하는팀")
        val workspaceId = requireNotNull(workspace.id)
        val adminId = requireNotNull(fixtures.addMember(workspace, "관리자", WorkspaceMemberRole.ADMIN).id)
        val inviteeId = requireNotNull(fixtures.user(workspace, "피초대자").id)
        val invitationId = requireNotNull(
            workspaceInvitationRepository.save(
                WorkspaceInvitation.create(
                    workspaceId = workspaceId,
                    inviterUserId = adminId,
                    inviteeUserId = inviteeId,
                    inviteeEmail = "invitee@heymoa.com",
                    tokenDigest = InvitationTokenCodec().issue().digest,
                    expiresAt = Instant.now().plus(Duration.ofDays(1)),
                    role = WorkspaceMemberRole.MEMBER,
                ),
            ).id,
        )
        return Fixture(workspace, adminId, invitationId)
    }

    private data class Fixture(val workspace: Workspace, val adminId: String, val invitationId: String) {
        val workspaceId: String get() = requireNotNull(workspace.id)
    }
}
