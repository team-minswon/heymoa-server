package com.heymoa.project.application

import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.application.dto.PatchProjectTaskCommand
import com.heymoa.shared.application.FieldPatch
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PatchProjectTaskHandlerIT(
    private val patch: PatchProjectTaskHandler,
    private val knowledge: ProjectKnowledgeRepository,
    private val projects: ProjectRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `카드에 보인 담당이 사람으로 풀린 회의 라벨이면 덮은 것이 아니고 보내지 않은 필드는 그대로다`() {
        val f = fixtures.memberWithNote()
        val taskId = requireNotNull(fixtures.task(f.projectId, "초안", assignee = fixtures.speakerLabelResolvedTo(f)).id)
        val other = Assignee.user(requireNotNull(fixtures.addMember(f.workspace).id))
        val before = requireNotNull(projects.findById(f.projectId)).approvalVersion

        val patched = patch(
            PatchProjectTaskCommand(
                f.userId,
                f.workspaceId,
                f.projectId,
                taskId,
                assignee = FieldPatch("assignee", other, Assignee.user(f.userId)),
            ),
        )

        assertThat(patched.overwritten).isEmpty()
        val task = requireNotNull(knowledge.findTask(f.projectId, taskId))
        assertThat(task.assignee).isEqualTo(other)
        assertThat(task.revision).isEqualTo(2)
        assertThat(task.content).isEqualTo("초안")
        assertThat(task.taskStatus).isEqualTo(KnowledgeTaskStatus.OPEN)
        assertThat(requireNotNull(projects.findById(f.projectId)).approvalVersion).isEqualTo(before + 1)
        assertThat(fixtures.changeSources(taskId)).containsExactly("MEMBER", "AGENT_CHAT")
    }

    @Test
    fun `카드 뒤 사람이 같은 필드를 바꿨으면 에이전트 값으로 덮고 그 필드를 알린다`() {
        val f = fixtures.memberWithNote()
        val taskId = requireNotNull(fixtures.task(f.projectId, "사람이 고친 내용").id)

        val patched = patch(
            PatchProjectTaskCommand(
                f.userId,
                f.workspaceId,
                f.projectId,
                taskId,
                content = FieldPatch("content", "에이전트 내용", "카드에 보인 내용"),
            ),
        )

        assertThat(patched.overwritten).containsExactly("content")
        assertThat(requireNotNull(knowledge.findTask(f.projectId, taskId)).content).isEqualTo("에이전트 내용")
    }
}
