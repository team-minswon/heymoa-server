package com.heymoa.workspace.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.WorkspaceMemberQueryDao
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WorkspaceMemberQueryDaoImplIT(
    private val workspaceMemberQueryDao: WorkspaceMemberQueryDao,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `워크스페이스 멤버를 가입순으로 조회한다`() {
        val workspace = fixtures.workspace()
        val workspaceId = requireNotNull(workspace.id)
        // 이 이메일을 아래에서 단언하므로 `addMember`(이름만 받는다) 대신 조각을 직접 엮는다.
        val admin = fixtures.user(workspace, "관리자", "admin@heymoa.com")
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)
        val member = fixtures.addMember(workspace, "멤버")

        val result = workspaceMemberQueryDao.findAllByWorkspaceId(workspaceId)

        assertThat(result).hasSize(2)
        assertThat(result[0].userId).isEqualTo(admin.id)
        assertThat(result[0].name).isEqualTo("관리자")
        assertThat(result[0].email).isEqualTo("admin@heymoa.com")
        assertThat(result[0].role).isEqualTo(WorkspaceMemberRole.ADMIN)
        assertThat(result[0].joinedAt).isNotNull()
        assertThat(result[1].userId).isEqualTo(member.id)
        assertThat(result[1].role).isEqualTo(WorkspaceMemberRole.MEMBER)
    }
}
