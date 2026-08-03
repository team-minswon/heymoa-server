package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.exception.InvitationAccessDeniedException
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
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

class DeclineWorkspaceInvitationServiceIT(
    private val declineWorkspaceInvitationService: DeclineWorkspaceInvitationService,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val jdbcTemplate: org.springframework.jdbc.core.JdbcTemplate,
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
        val outsiderId = requireNotNull(saveUser("제3자", "outsider@heymoa.com", f.workspaceId).id)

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

    @Test
    fun `만료된 초대는 거절하면 409가 나고 EXPIRED 전이가 남는다`() {
        val f = fixture()
        jdbcTemplate.update(
            "UPDATE workspace_invitations SET expires_at = now() - interval '1 hour' WHERE id = ?",
            f.invitationId,
        )

        assertThatThrownBy { declineWorkspaceInvitationService(f.invitationId, f.inviteeId) }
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
        return Fixture(workspaceId, inviteeId, invitationId)
    }

    private fun saveUser(name: String, email: String, workspaceId: String): User =
        userJpaRepository.save(User(name = name, email = email, image = null, defaultWorkspaceId = workspaceId))

    private data class Fixture(val workspaceId: String, val inviteeId: String, val invitationId: String)
}
