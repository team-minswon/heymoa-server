package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class CancelWorkspaceInvitationServiceIT(
    private val cancelWorkspaceInvitationService: CancelWorkspaceInvitationService,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val jdbcTemplate: org.springframework.jdbc.core.JdbcTemplate,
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
        val memberId = requireNotNull(saveUser("일반멤버", "member@heymoa.com", f.workspaceId).id)
        workspaceMemberJpaRepository.save(WorkspaceMember(f.workspaceId, memberId, WorkspaceMemberRole.MEMBER))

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
        val otherWorkspaceId = requireNotNull(workspaceJpaRepository.save(Workspace.create("다른팀")).id)
        val otherAdminId = requireNotNull(saveUser("다른관리자", "other-admin@heymoa.com", otherWorkspaceId).id)
        workspaceMemberJpaRepository.save(WorkspaceMember(otherWorkspaceId, otherAdminId, WorkspaceMemberRole.ADMIN))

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
        val workspaceId = requireNotNull(workspaceJpaRepository.save(Workspace.create("초대하는팀")).id)
        val adminId = requireNotNull(saveUser("관리자", "admin@heymoa.com", workspaceId).id)
        val inviteeId = requireNotNull(saveUser("피초대자", "invitee@heymoa.com", workspaceId).id)
        workspaceMemberJpaRepository.save(WorkspaceMember(workspaceId, adminId, WorkspaceMemberRole.ADMIN))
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
        return Fixture(workspaceId, adminId, invitationId)
    }

    private fun saveUser(name: String, email: String, workspaceId: String): User =
        userJpaRepository.save(User(name = name, email = email, image = null, defaultWorkspaceId = workspaceId))

    private data class Fixture(val workspaceId: String, val adminId: String, val invitationId: String)
}
