package com.heymoa.project.application

import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.application.dto.PatchProjectTaskCommand
import com.heymoa.shared.application.FieldPatch
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** 에이전트의 바꾼 필드만 덮어쓰기가 무엇을 덮었다고 알리는지, 이력에 무엇을 남기는지 봅니다. */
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
        // 다시 읽어 봅니다 — 명시 저장이 빠지면 할 일도 프로젝트 판도 옛 값입니다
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
