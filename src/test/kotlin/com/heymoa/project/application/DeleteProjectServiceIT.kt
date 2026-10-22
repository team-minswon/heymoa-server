package com.heymoa.project.application

import com.heymoa.note.application.CreateNoteService
import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class DeleteProjectServiceIT(
    private val delete: DeleteProjectService,
    private val capture: CaptureProjectSummaryRequestService,
    private val projects: ProjectRepository,
    private val requests: ProjectAnalysisRequestRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val createNote: CreateNoteService,
    private val jdbc: JdbcTemplate,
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

    /**
     * 삭제는 프로젝트를 잠그지 않고 「노트가 있나」만 봅니다. 그 사이 커밋 전 노트가 끼면 FK 가 마지막 방어선이고, 어느 쪽이
     * 이기든 **프로젝트 없는 노트**나 **노트가 있는데 사라진 프로젝트**가 남으면 안 됩니다. 진 쪽의 예외 종류는 여기서 안 봅니다.
     */
    @Test
    fun `프로젝트 삭제와 노트 생성이 겹쳐도 한쪽만 성공하고 프로젝트 없는 노트가 남지 않는다`() {
        repeat(ROUNDS) {
            val workspace = fixtures.workspace()
            val workspaceId = requireNotNull(workspace.id)
            val user = fixtures.user()
            val userId = requireNotNull(user.id)
            fixtures.member(workspace, user, WorkspaceMemberRole.ADMIN)
            val projectId = requireNotNull(fixtures.project(workspace).id)

            val (created, deleted) = runConcurrently(
                { createNote(CreateNoteCommand(userId, projectId, "경합 회의")) },
                { delete(userId, workspaceId, projectId) },
            )

            assertThat(listOf(created, deleted).count { it.isSuccess }).isEqualTo(1)
            val notes = jdbc.queryForObject(
                "SELECT count(*) FROM notes WHERE project_id = ?",
                Int::class.java,
                projectId,
            )
            if (created.isSuccess) {
                assertThat(projects.findById(projectId)).isNotNull()
                assertThat(notes).isEqualTo(1)
            } else {
                assertThat(projects.findById(projectId)).isNull()
                assertThat(notes).isZero()
            }
        }
    }

    private companion object {
        const val ROUNDS = 5
    }
}
