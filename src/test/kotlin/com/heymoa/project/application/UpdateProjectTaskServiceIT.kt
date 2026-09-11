package com.heymoa.project.application

import com.heymoa.project.application.dto.CreateProjectTaskCommand
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/** 사람의 할 일 변경이 판·이력·프로젝트 판을 언제 올리고 언제 그대로 두는지 봅니다. 만들기도 같은 규칙이라 함께 둡니다. */
class UpdateProjectTaskServiceIT(
    private val update: UpdateProjectTaskService,
    private val create: CreateProjectTaskService,
    private val revisions: GetProjectTaskRevisionsService,
    private val projects: ProjectRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `할 일을 만들면 판 1 이력에 만든 사람이 남고 프로젝트 판이 오른다`() {
        val f = fixtures.memberWithNote()
        val before = approvalVersion(f)

        val task = create(CreateProjectTaskCommand(f.userId, f.workspaceId, f.projectId, "초안", null, null))

        assertThat(task.revision).isEqualTo(1)
        assertThat(approvalVersion(f)).isEqualTo(before + 1)
        val history = revisions(f.userId, f.workspaceId, f.projectId, task.taskId)
        assertThat(history).singleElement().satisfies({
            assertThat(it.changedBy).isEqualTo(f.userId)
            assertThat(it.approvalId).isNull()
        })
    }

    @Test
    fun `값을 바꾸면 할 일 판과 이력이 늘고 프로젝트 판이 오른다`() {
        val f = fixtures.memberWithNote()
        val taskId = requireNotNull(fixtures.task(f.projectId, "초안").id)
        val before = approvalVersion(f)

        val result = update(command(f, taskId, 1, KnowledgeTaskStatus.COMPLETED, "민수"))

        assertThat(result.revision).isEqualTo(2)
        assertThat(approvalVersion(f)).isEqualTo(before + 1)
        val history = revisions(f.userId, f.workspaceId, f.projectId, taskId)
        assertThat(history.map { it.revision }).containsExactly(1L, 2L)
        assertThat(history.last().changedBy).isEqualTo(f.userId)
        assertThat(history.last().taskStatus).isEqualTo(KnowledgeTaskStatus.COMPLETED)
        assertThat(history.last().assigneeText).isEqualTo("민수")
    }

    @Test
    fun `값이 같으면 할 일 판도 이력도 프로젝트 판도 그대로다`() {
        val f = fixtures.memberWithNote()
        val taskId = requireNotNull(fixtures.task(f.projectId, "초안").id)
        val before = approvalVersion(f)

        val result = update(command(f, taskId, 1, KnowledgeTaskStatus.OPEN, null))

        assertThat(result.revision).isEqualTo(1)
        assertThat(approvalVersion(f)).isEqualTo(before)
        assertThat(revisions(f.userId, f.workspaceId, f.projectId, taskId)).hasSize(1)
    }

    @Test
    fun `읽은 판이 낡았으면 충돌이고 이력과 프로젝트 판이 늘지 않는다`() {
        val f = fixtures.memberWithNote()
        val taskId = requireNotNull(fixtures.task(f.projectId, "초안").id)
        update(command(f, taskId, 1, KnowledgeTaskStatus.COMPLETED, null))
        val before = approvalVersion(f)

        assertThatThrownBy { update(command(f, taskId, 1, KnowledgeTaskStatus.CANCELLED, null)) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)

        assertThat(approvalVersion(f)).isEqualTo(before)
        assertThat(revisions(f.userId, f.workspaceId, f.projectId, taskId).map { it.revision }).containsExactly(1L, 2L)
    }

    private fun approvalVersion(f: MemberWithNote) = requireNotNull(projects.findById(f.projectId)).approvalVersion

    private fun command(
        f: MemberWithNote,
        taskId: String,
        revision: Long,
        status: KnowledgeTaskStatus,
        assignee: String?,
    ) = UpdateProjectTaskCommand(f.userId, f.workspaceId, f.projectId, taskId, revision, "초안", status, assignee, null)
}
