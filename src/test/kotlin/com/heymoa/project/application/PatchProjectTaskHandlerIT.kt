package com.heymoa.project.application

import com.heymoa.analysis.domain.Assignee
import com.heymoa.common.application.FieldPatch
import com.heymoa.project.application.dto.PatchProjectTaskCommand
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

/** 에이전트의 바꾼 필드만 덮어쓰기가 무엇을 덮었다고 알리는지, 이력에 무엇을 남기는지 봅니다. */
class PatchProjectTaskHandlerIT(
    private val patch: PatchProjectTaskHandler,
    private val knowledge: ProjectKnowledgeRepository,
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `카드에 보인 담당이 사람으로 풀린 회의 라벨이면 덮은 것이 아니고 보내지 않은 필드는 그대로다`() {
        val f = fixtures.memberWithNote()
        val taskId = requireNotNull(fixtures.task(f.projectId, "초안", assignee = fixtures.speakerLabelResolvedTo(f)).id)
        val other = Assignee.user(requireNotNull(fixtures.addMember(f.workspace).id))

        val patched = patch(
            PatchProjectTaskCommand(
                f.userId,
                f.workspaceId,
                f.projectId,
                taskId,
                assignee = FieldPatch(other, Assignee.user(f.userId)),
            ),
        )

        assertThat(patched.overwritten).isEmpty()
        val task = requireNotNull(knowledge.findTask(f.projectId, taskId))
        assertThat(task.assignee).isEqualTo(other)
        assertThat(task.content).isEqualTo("초안")
        assertThat(task.taskStatus).isEqualTo(KnowledgeTaskStatus.OPEN)
        assertThat(changeSources(taskId)).containsExactly("MEMBER", "AGENT_CHAT")
    }

    private fun changeSources(taskId: String) = jdbc.queryForList(
        "SELECT change_source FROM project_task_revisions WHERE task_id = ? ORDER BY revision",
        String::class.java,
        taskId,
    )
}
