package com.heymoa.project.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class DeleteProjectServiceIT(
    private val delete: DeleteProjectService,
    private val capture: CaptureProjectSummaryRequestService,
    private val projects: ProjectRepository,
    private val requests: ProjectAnalysisRequestRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `회의 없는 프로젝트는 요약 요청이 있어도 삭제하고 소유 기록을 함께 정리합니다`() {
        val workspace = fixtures.workspace()
        val user = fixtures.user()
        fixtures.member(workspace, user, WorkspaceMemberRole.ADMIN)
        val project = fixtures.project(workspace)
        val projectId = requireNotNull(project.id)
        val userId = requireNotNull(user.id)
        val workspaceId = requireNotNull(workspace.id)
        val requestId = TSID.Factory.getTsid().toString()
        capture(userId, workspaceId, projectId, requestId, 0, 0)
        delete(userId, workspaceId, projectId)
        assertThat(projects.findById(projectId)).isNull()
        assertThat(requests.findById(requestId)).isNull()
        assertThat(summaries.findByProjectId(projectId)).isNull()
    }
}
