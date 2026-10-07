package com.heymoa.project.application

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.project.application.dto.CreateProjectTaskCommand
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant

/** 사람의 할 일 변경이 판·이력·프로젝트 판을 언제 올리고 언제 그대로 두는지 봅니다. 만들기도 같은 규칙이라 함께 둡니다. */
class UpdateProjectTaskServiceIT(
    private val update: UpdateProjectTaskService,
    private val create: CreateProjectTaskService,
    private val revisions: GetProjectTaskRevisionsService,
    private val projects: ProjectRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val segments: TranscriptSegmentRepository,
    private val participants: NoteParticipantRepository,
    private val labels: SpeakerAssignmentRepository,
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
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
    fun `공개 경로 command 의 이력은 MEMBER 이고 변경 경로를 AGENT_CHAT 으로 주면 AGENT_CHAT 이다`() {
        val f = fixtures.memberWithNote()
        val member = create(CreateProjectTaskCommand(f.userId, f.workspaceId, f.projectId, "초안", null, null))
        val agent = create(
            CreateProjectTaskCommand(
                f.userId,
                f.workspaceId,
                f.projectId,
                "에이전트 초안",
                null,
                null,
                ProjectTaskChangeSource.AGENT_CHAT,
            ),
        )
        update(
            UpdateProjectTaskCommand(
                f.userId, f.workspaceId, f.projectId, member.taskId, 1, "초안", KnowledgeTaskStatus.COMPLETED, null, null,
                ProjectTaskChangeSource.AGENT_CHAT,
            ),
        )

        assertThat(changeSources(agent.taskId)).containsExactly("AGENT_CHAT")
        assertThat(changeSources(member.taskId)).containsExactly("MEMBER", "AGENT_CHAT")
    }

    @Test
    fun `값을 바꾸면 할 일 판과 이력이 늘고 프로젝트 판이 오른다`() {
        val f = fixtures.memberWithNote()
        val taskId = requireNotNull(fixtures.task(f.projectId, "초안").id)
        val before = approvalVersion(f)

        val result = update(command(f, taskId, 1, KnowledgeTaskStatus.COMPLETED, Assignee.user(f.userId)))

        assertThat(result.revision).isEqualTo(2)
        assertThat(approvalVersion(f)).isEqualTo(before + 1)
        val history = revisions(f.userId, f.workspaceId, f.projectId, taskId)
        assertThat(history.map { it.revision }).containsExactly(1L, 2L)
        assertThat(history.last().changedBy).isEqualTo(f.userId)
        assertThat(history.last().taskStatus).isEqualTo(KnowledgeTaskStatus.COMPLETED)
        assertThat(history.last().assignee)
            .isEqualTo(ResolvedAssignee.Person(AssigneeType.USER, f.userId, f.user.name, f.user.image))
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
    fun `사람으로 풀린 회의 라벨 담당을 읽은 대로 돌려보내면 라벨이 남고 판이 오르지 않는다`() {
        val f = fixtures.memberWithNote()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        segments.save(TranscriptSegment.create(session, f.noteId, 1, "발언", 0, 99).apply { assignSpeaker("S1") })
        val participant = participants.saveAll(listOf(NoteParticipant.member(f.noteId, f.userId))).single()
        labels.save(SpeakerAssignment.create(f.noteId, "S1", participant.id, f.userId))
        val label = Assignee.speaker(f.noteId, "S1")
        val taskId = requireNotNull(fixtures.task(f.projectId, "초안", assignee = label).id)
        val before = approvalVersion(f)

        val result = update(command(f, taskId, 1, KnowledgeTaskStatus.OPEN, Assignee.user(f.userId)))

        assertThat(result.revision).isEqualTo(1)
        assertThat(
            result.assignee,
        ).isEqualTo(ResolvedAssignee.Person(AssigneeType.USER, f.userId, f.user.name, f.user.image))
        assertThat(knowledge.findTask(f.projectId, taskId)?.assignee).isEqualTo(label)
        assertThat(approvalVersion(f)).isEqualTo(before)
    }

    @Test
    fun `읽은 판이 낡았으면 충돌이고 이력과 프로젝트 판이 늘지 않는다`() {
        val f = fixtures.memberWithNote()
        val taskId = requireNotNull(fixtures.task(f.projectId, "초안").id)
        update(command(f, taskId, 1, KnowledgeTaskStatus.COMPLETED, null))
        val before = approvalVersion(f)
        val stranger = Assignee.user(fixtures.memberWithNote().userId)

        assertThatThrownBy { update(command(f, taskId, 1, KnowledgeTaskStatus.CANCELLED, null)) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        // 판이 낡았으면 담당이 잘못됐어도 다시 읽으라는 충돌이 먼저입니다
        assertThatThrownBy { update(command(f, taskId, 1, KnowledgeTaskStatus.CANCELLED, stranger)) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)

        assertThat(approvalVersion(f)).isEqualTo(before)
        assertThat(revisions(f.userId, f.workspaceId, f.projectId, taskId).map { it.revision }).containsExactly(1L, 2L)
    }

    @Test
    fun `워크스페이스 밖 사람을 담당으로 고르면 거절하고 판을 올리지 않는다`() {
        val f = fixtures.memberWithNote()
        val taskId = requireNotNull(fixtures.task(f.projectId, "초안").id)
        val stranger = Assignee.user(fixtures.memberWithNote().userId)

        assertThatThrownBy { update(command(f, taskId, 1, KnowledgeTaskStatus.OPEN, stranger)) }
            .isInstanceOf(ProjectKnowledgeItemInvalidException::class.java)

        assertThat(revisions(f.userId, f.workspaceId, f.projectId, taskId)).hasSize(1)
        assertThat(knowledge.findTask(f.projectId, taskId)?.revision).isEqualTo(1)
    }

    private fun changeSources(taskId: String) = jdbc.queryForList(
        "SELECT change_source FROM project_task_revisions WHERE task_id = ? ORDER BY revision",
        String::class.java,
        taskId,
    )

    private fun approvalVersion(f: MemberWithNote) = requireNotNull(projects.findById(f.projectId)).approvalVersion

    private fun command(
        f: MemberWithNote,
        taskId: String,
        revision: Long,
        status: KnowledgeTaskStatus,
        assignee: Assignee?,
    ) = UpdateProjectTaskCommand(f.userId, f.workspaceId, f.projectId, taskId, revision, "초안", status, assignee, null)
}
