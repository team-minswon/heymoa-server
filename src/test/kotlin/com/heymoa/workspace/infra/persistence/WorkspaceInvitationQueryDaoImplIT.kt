package com.heymoa.workspace.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.InvitationTokenCodec
import com.heymoa.workspace.application.WorkspaceInvitationQueryDao
import com.heymoa.workspace.application.WorkspaceInvitationRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class WorkspaceInvitationQueryDaoImplIT(
    private val workspaceInvitationQueryDao: WorkspaceInvitationQueryDao,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `워크스페이스의 PENDING 초대만 최신순으로 조회한다`() {
        val workspaceId = requireNotNull(workspaceJpaRepository.save(Workspace.create("제품팀")).id)
        val inviterId = requireNotNull(saveUser("관리자", "admin@heymoa.com", workspaceId).id)
        val firstInviteeId = requireNotNull(saveUser("첫째", "first@heymoa.com", workspaceId).id)
        val secondInviteeId = requireNotNull(saveUser("둘째", "second@heymoa.com", workspaceId).id)
        val declinedInviteeId = requireNotNull(saveUser("거절자", "declined@heymoa.com", workspaceId).id)

        val first = workspaceInvitationRepository.save(
            invitation(workspaceId, inviterId, firstInviteeId, "first@heymoa.com", WorkspaceMemberRole.MEMBER),
        )
        val second = workspaceInvitationRepository.save(
            invitation(workspaceId, inviterId, secondInviteeId, "second@heymoa.com", WorkspaceMemberRole.ADMIN),
        )
        workspaceInvitationRepository.save(
            invitation(workspaceId, inviterId, declinedInviteeId, "declined@heymoa.com", WorkspaceMemberRole.MEMBER)
                .also { it.decline() },
        )

        val result = workspaceInvitationQueryDao.findPendingByWorkspaceId(workspaceId)

        assertThat(result).hasSize(2)
        assertThat(result.map { it.invitationId }).containsExactly(second.id, first.id)
        val latest = result.first()
        assertThat(latest.inviteeName).isEqualTo("둘째")
        assertThat(latest.inviteeEmail).isEqualTo("second@heymoa.com")
        assertThat(latest.role).isEqualTo(WorkspaceMemberRole.ADMIN)
        assertThat(latest.inviterName).isEqualTo("관리자")
        assertThat(latest.createdAt).isNotNull()
    }

    @Test
    fun `미가입자 초대는 이름 없이 이메일로 조회된다`() {
        val workspaceId = requireNotNull(workspaceJpaRepository.save(Workspace.create("제품팀")).id)
        val inviterId = requireNotNull(saveUser("관리자", "admin@heymoa.com", workspaceId).id)
        workspaceInvitationRepository.save(
            WorkspaceInvitation.create(
                workspaceId = workspaceId,
                inviterUserId = inviterId,
                inviteeUserId = null,
                inviteeEmail = "stranger@heymoa.com",
                tokenDigest = InvitationTokenCodec().issue().digest,
                expiresAt = Instant.now().plus(Duration.ofDays(1)),
                role = WorkspaceMemberRole.MEMBER,
            ),
        )

        val result = workspaceInvitationQueryDao.findPendingByWorkspaceId(workspaceId)

        assertThat(result).hasSize(1)
        assertThat(result.first().inviteeName).isNull()
        assertThat(result.first().inviteeEmail).isEqualTo("stranger@heymoa.com")
        assertThat(result.first().expiresAt).isNotNull()
    }

    private fun saveUser(name: String, email: String, workspaceId: String): User =
        userJpaRepository.save(User(name = name, email = email, image = null, defaultWorkspaceId = workspaceId))

    private fun invitation(
        workspaceId: String,
        inviterId: String,
        inviteeId: String,
        inviteeEmail: String,
        role: WorkspaceMemberRole,
    ): WorkspaceInvitation = WorkspaceInvitation.create(
        workspaceId = workspaceId,
        inviterUserId = inviterId,
        inviteeUserId = inviteeId,
        inviteeEmail = inviteeEmail,
        tokenDigest = InvitationTokenCodec().issue().digest,
        expiresAt = Instant.now().plus(Duration.ofDays(1)),
        role = role,
    )
}
