package com.heymoa.workspace.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.WorkspaceInvitationQueryDao
import com.heymoa.workspace.application.WorkspaceInvitationRepository
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WorkspaceInvitationQueryDaoImplIT(
    private val workspaceInvitationQueryDao: WorkspaceInvitationQueryDao,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `워크스페이스의 PENDING 초대만 최신순으로 조회한다`() {
        val workspace = fixtures.workspace()
        val workspaceId = requireNotNull(workspace.id)
        val inviterId = requireNotNull(fixtures.user(workspace, "관리자").id)
        val firstInviteeId = requireNotNull(fixtures.user(workspace, "첫째").id)
        // 이 이메일만 아래에서 단언하므로 값을 고정한다. 나머지는 UUID 기본값으로 충분하다.
        val secondInviteeId = requireNotNull(fixtures.user(workspace, "둘째", "second@heymoa.com").id)
        val declinedInviteeId = requireNotNull(fixtures.user(workspace, "거절자").id)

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
}
