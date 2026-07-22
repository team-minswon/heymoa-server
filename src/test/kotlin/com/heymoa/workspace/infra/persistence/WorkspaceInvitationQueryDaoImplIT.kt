package com.heymoa.workspace.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.WorkspaceInvitationQueryDao
import com.heymoa.workspace.application.WorkspaceInvitationRepository
import com.heymoa.workspace.application.WorkspaceMemberQueryDao
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WorkspaceInvitationQueryDaoImplIT(
    private val workspaceInvitationQueryDao: WorkspaceInvitationQueryDao,
    private val workspaceMemberQueryDao: WorkspaceMemberQueryDao,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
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
            WorkspaceInvitation.create(workspaceId, inviterId, firstInviteeId, WorkspaceMemberRole.MEMBER),
        )
        val second = workspaceInvitationRepository.save(
            WorkspaceInvitation.create(workspaceId, inviterId, secondInviteeId, WorkspaceMemberRole.ADMIN),
        )
        workspaceInvitationRepository.save(
            WorkspaceInvitation.create(workspaceId, inviterId, declinedInviteeId, WorkspaceMemberRole.MEMBER)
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
    fun `워크스페이스 멤버를 가입순으로 조회한다`() {
        val workspaceId = requireNotNull(workspaceJpaRepository.save(Workspace.create("제품팀")).id)
        val adminId = requireNotNull(saveUser("관리자", "admin@heymoa.com", workspaceId).id)
        val memberId = requireNotNull(saveUser("멤버", "member@heymoa.com", workspaceId).id)
        workspaceMemberJpaRepository.save(WorkspaceMember(workspaceId, adminId, WorkspaceMemberRole.ADMIN))
        workspaceMemberJpaRepository.save(WorkspaceMember(workspaceId, memberId, WorkspaceMemberRole.MEMBER))

        val result = workspaceMemberQueryDao.findAllByWorkspaceId(workspaceId)

        assertThat(result).hasSize(2)
        assertThat(result[0].userId).isEqualTo(adminId)
        assertThat(result[0].name).isEqualTo("관리자")
        assertThat(result[0].email).isEqualTo("admin@heymoa.com")
        assertThat(result[0].role).isEqualTo(WorkspaceMemberRole.ADMIN)
        assertThat(result[0].joinedAt).isNotNull()
        assertThat(result[1].userId).isEqualTo(memberId)
        assertThat(result[1].role).isEqualTo(WorkspaceMemberRole.MEMBER)
    }

    private fun saveUser(name: String, email: String, workspaceId: String): User =
        userJpaRepository.save(User(name = name, email = email, image = null, defaultWorkspaceId = workspaceId))
}
