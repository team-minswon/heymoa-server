package com.heymoa.project.application

import com.heymoa.note.application.CreateNoteService
import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.project.application.exception.ProjectHasNotesException
import com.heymoa.shared.application.exception.ProjectNotFoundException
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
    private val projects: ProjectRepository,
    private val createNote: CreateNoteService,
    private val jdbc: JdbcTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    /**
     * 개념 요약 생성 코드는 걷었지만(APP-1541) 표와 옛 행은 운영에 남아 있습니다. 엔티티가 없어 행을 SQL 로 직접 넣습니다.
     * 프로젝트 삭제가 이 행들의 FK 에 걸리지 않고 CASCADE 로 함께 지우는지 봅니다. 표를 지우는 마이그레이션과 함께 지웁니다.
     */
    @Test
    fun `회의 없는 프로젝트는 옛 요약 행이 남아 있어도 삭제하고 그 행을 함께 정리합니다`() {
        val workspace = fixtures.workspace()
        val user = fixtures.user()
        fixtures.member(workspace, user, WorkspaceMemberRole.ADMIN)
        val project = fixtures.project(workspace)
        val projectId = requireNotNull(project.id)
        val userId = requireNotNull(user.id)
        val workspaceId = requireNotNull(workspace.id)
        val requestId = TSID.Factory.getTsid().toString()
        jdbc.update(
            """
            INSERT INTO project_analysis_requests
                (id, project_id, requested_by, purpose, description_revision, approval_version, request_body,
                 created_at, updated_at)
            VALUES (?, ?, ?, 'CONCEPT_SUMMARY', 0, 0, '{}', now(), now())
            """.trimIndent(),
            requestId,
            projectId,
            userId,
        )
        jdbc.update(
            """
            INSERT INTO project_concept_summaries
                (project_id, status, generation_request_id, success_request_id, created_at, updated_at)
            VALUES (?, 'SUCCEEDED', ?, ?, now(), now())
            """.trimIndent(),
            projectId,
            requestId,
            requestId,
        )
        jdbc.update(
            """
            INSERT INTO project_summary_statements (id, request_id, section, title, explanation, created_at, updated_at)
            VALUES (?, ?, 'DIRECTION', '제목', '설명', now(), now())
            """.trimIndent(),
            TSID.Factory.getTsid().toString(),
            requestId,
        )

        delete(userId, workspaceId, projectId)

        assertThat(projects.findById(projectId)).isNull()
        assertThat(count("project_analysis_requests WHERE id = ?", requestId)).isZero()
        assertThat(count("project_concept_summaries WHERE project_id = ?", projectId)).isZero()
        assertThat(count("project_summary_statements WHERE request_id = ?", requestId)).isZero()
    }

    /**
     * 삭제는 프로젝트를 `FOR UPDATE`, 노트 생성은 `FOR SHARE` 로 잡아 직렬화됩니다. 어느 쪽이 이기든 **프로젝트 없는 노트**나
     * **노트가 있는데 사라진 프로젝트**가 남으면 안 되고, 진 쪽은 FK 위반(500)이 아니라 업무 예외로 끝나야 합니다(APP-1389).
     */
    @Test
    fun `프로젝트 삭제와 노트 생성이 겹쳐도 한쪽만 성공하고 진 쪽은 업무 예외로 거절된다`() {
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
            val notes = count("notes WHERE project_id = ?", projectId)
            if (created.isSuccess) {
                assertThat(deleted.exceptionOrNull()).isInstanceOf(ProjectHasNotesException::class.java)
                assertThat(projects.findById(projectId)).isNotNull()
                assertThat(notes).isEqualTo(1)
            } else {
                assertThat(created.exceptionOrNull()).isInstanceOf(ProjectNotFoundException::class.java)
                assertThat(projects.findById(projectId)).isNull()
                assertThat(notes).isZero()
            }
        }
    }

    private fun count(from: String, id: String): Int? =
        jdbc.queryForObject("SELECT count(*) FROM $from", Int::class.java, id)

    private companion object {
        const val ROUNDS = 10
    }
}
