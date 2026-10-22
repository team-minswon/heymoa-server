package com.heymoa.project.application

import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class GetProjectKnowledgeChangesServiceIT(
    private val changes: GetProjectKnowledgeChangesService,
    private val fixtures: Fixtures,
    private val projects: ProjectRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val jdbc: JdbcTemplate,
    private val transactionManager: PlatformTransactionManager,
    private val updateTask: UpdateProjectTaskService,
    private val deleteNote: com.heymoa.note.application.DeleteNoteService,
) : AbstractIntegrationTest() {
    private lateinit var f: MemberWithNote
    private lateinit var kept: String
    private lateinit var ended: String
    private lateinit var later: String
    private lateinit var task: String

    /** 판 1 확정이 노드 둘을, 판 2 확정이 노드 하나를 만들고 판 1 노드 하나를 끝냅니다. 판 3 은 사람이 만든 할 일입니다. */
    @BeforeEach
    fun prepare() {
        f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val first = fixtures.meetingApproval(f, approvalVersion = 1)
        val (a, b) = fixtures.approvedNodes(
            f,
            ProposalKind.DECISION to "남는 결정",
            ProposalKind.ISSUE to "끝난 쟁점",
            approval = first,
        )
        kept = a.itemId
        ended = b.itemId
        val secondNote = fixtures.note(f.project, "다음 회의")
        val second = fixtures.meetingApproval(f, secondNote, approvalVersion = 2)
        later = fixtures.approvedNodes(f, ProposalKind.DECISION to "새 결정", note = secondNote, approval = second)
            .single().itemId
        task = requireNotNull(fixtures.task(f.projectId, approvalVersion = 3).id)
        TransactionTemplate(transactionManager).executeWithoutResult {
            fixtures.endNode(f.projectId, ended, Instant.now(), second.id)
            val project = requireNotNull(projects.findById(f.projectId))
            repeat(3) { project.advanceApproval() }
            projects.save(project)
        }
    }

    @Test
    fun `since 뒤의 확정 판 · 끝낸 판 · 할 일 판으로 바뀐 항목과 끝난 항목을 가른다`() {
        assertThat(read(0)).isEqualTo(listOf(kept, later, task).sorted() to listOf(ended))
        assertThat(read(1)).isEqualTo(listOf(later, task).sorted() to listOf(ended))
        assertThat(read(2)).isEqualTo(listOf(task) to emptyList<String>())
        assertThat(read(3)).isEqualTo(emptyList<String>() to emptyList<String>())
        assertThat(changes(f.userId, f.workspaceId, f.projectId, 3, null, 100).approvalVersion).isEqualTo(3)
    }

    @Test
    fun `이어 읽기는 첫 쪽이 본 판에 고정하고 판이 오르면 충돌이다`() {
        val first = changes(f.userId, f.workspaceId, f.projectId, 0, null, 2)
        val next = requireNotNull(first.nextAfterId)
        val rest = changes(f.userId, f.workspaceId, f.projectId, 0, first.approvalVersion to next, 2)

        val all = (first.items + rest.items).map { it.reference.itemId } + first.endedItemIds + rest.endedItemIds
        assertThat(all).containsExactlyInAnyOrder(kept, ended, later, task)
        assertThatThrownBy { changes(f.userId, f.workspaceId, f.projectId, 0, 2L to next, 2) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
    }

    @Test
    fun `판 칼럼이 없던 사람 할 일 판보다 앞선 since 는 전체를 돌려준다`() {
        jdbc.update("UPDATE project_task_revisions SET approval_version = NULL WHERE task_id = ?", task)

        assertThat(read(2)).isEqualTo(listOf(kept, later, task).sorted() to listOf(ended))
        assertThat(read(3)).isEqualTo(emptyList<String>() to emptyList<String>())
    }

    @Test
    fun `사람이 할 일을 고치면 오른 판 뒤의 변경분에 그 할 일만 나온다`() {
        updateTask(
            UpdateProjectTaskCommand(
                f.userId,
                f.workspaceId,
                f.projectId,
                task,
                1,
                "고친 할 일",
                KnowledgeTaskStatus.OPEN,
                null,
                null,
            ),
        )

        val result = changes(f.userId, f.workspaceId, f.projectId, 3, null, 100)
        assertThat(result.approvalVersion).isEqualTo(4)
        assertThat(result.items.map { it.reference.itemId to it.content }).containsExactly(task to "고친 할 일")
        assertThat(result.endedItemIds).isEmpty()
    }

    @Test
    fun `회의를 삭제하면 승계 결정은 유지하고 근거가 바뀐 항목을 새 판의 변경분으로 돌려준다`() {
        deleteNote(f.userId, f.noteId)

        val result = changes(f.userId, f.workspaceId, f.projectId, 3, null, 100)
        assertThat(result.approvalVersion).isEqualTo(4)
        assertThat(result.items.map { it.reference.itemId }).contains(kept)
        assertThat(result.endedItemIds).contains(ended)
        assertThat(knowledge.findNode(f.projectId, kept)).isNotNull()
        assertThat(knowledge.findNode(f.projectId, ended)?.endedAt).isNotNull()
    }

    private fun read(since: Long) = changes(f.userId, f.workspaceId, f.projectId, since, null, 100)
        .let { result -> result.items.map { it.reference.itemId } to result.endedItemIds }
}
