package com.heymoa.project.infra.persistence

import com.heymoa.analysis.domain.Assignee
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.project.application.ProjectTaskQueryDao
import com.heymoa.project.application.dto.WorkspaceTaskCursor
import com.heymoa.project.application.dto.WorkspaceTaskFilter
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * 워크스페이스 단위 할 일 조회가 **프로젝트 경계를 넘고 워크스페이스 경계는 안 넘는지** 본다.
 *
 * 전에는 web 이 프로젝트마다 요청을 보내고 결과를 `flatMap` 한 뒤 **`useQueries` 결과 배열의
 * 인덱스로** 프로젝트를 대조해 이름을 붙였다 — 요청 하나가 실패해 배열이 밀리면 남의 프로젝트
 * 이름이 붙는다. 이름이 행에 실리는지도 여기서 못 박는다.
 */
class ProjectTaskQueryDaoIT(
    private val tasks: ProjectTaskQueryDao,
    private val fixtures: Fixtures,
    private val segments: TranscriptSegmentRepository,
    private val participants: NoteParticipantRepository,
    private val labels: SpeakerAssignmentRepository,
    private val knowledge: ProjectKnowledgeRepository,
) : AbstractIntegrationTest() {
    private val all = WorkspaceTaskFilter()
    private fun d(day: Int) = LocalDate.of(2026, 10, day)

    @Test
    fun `워크스페이스의 할 일을 프로젝트를 가로질러 조회하고 프로젝트 이름을 싣는다`() {
        val workspace = fixtures.workspace()
        val launch = fixtures.project(workspace, "출시")
        val ops = fixtures.project(workspace, "운영")
        val otherWorkspace = fixtures.workspace("남의 팀")
        fixtures.task(requireNotNull(launch.id), "배포 체크리스트")
        fixtures.task(requireNotNull(ops.id), "알람 정리")
        fixtures.task(requireNotNull(fixtures.project(otherWorkspace).id), "남의 할 일")

        val found = tasks.workspaceTaskPage(requireNotNull(workspace.id), all, null, null).tasks

        assertThat(found.map { it.content }).containsExactlyInAnyOrder("배포 체크리스트", "알람 정리")
        assertThat(found.single { it.content == "배포 체크리스트" }.projectName).isEqualTo("출시")
        assertThat(found.single { it.content == "알람 정리" }.projectName).isEqualTo("운영")
        assertThat(found.map { it.projectId }).containsExactlyInAnyOrder(launch.id, ops.id)
    }

    /** 프로젝트 단위 조회는 그대로다 — 새 경로가 옛 경로의 결과를 바꾸면 안 된다. */
    @Test
    fun `프로젝트 단위 조회는 그 프로젝트 것만 돌려준다`() {
        val workspace = fixtures.workspace()
        val launch = fixtures.project(workspace, "출시")
        val ops = fixtures.project(workspace, "운영")
        fixtures.task(requireNotNull(launch.id), "배포 체크리스트")
        fixtures.task(requireNotNull(ops.id), "알람 정리")

        val found = tasks.tasks(requireNotNull(launch.id))

        assertThat(found.map { it.content }).containsExactly("배포 체크리스트")
        assertThat(found.single().projectName).isEqualTo("출시")
    }

    /** 정렬 축은 (기한, id) 이고 기한 없음이 뒤다. 쪽을 이어 붙인 것이 한 번에 읽은 것과 같아야 하고, 같은 기한·기한 없음이 쪽 경계를 가른다. */
    @Test
    fun `기한 순으로 쪽을 이어 읽어도 한 번에 읽은 순서와 같고 빠지거나 겹치지 않는다`() {
        val created = fixtures.workspace()
        val workspace = requireNotNull(created.id)
        val project = requireNotNull(fixtures.project(created).id)
        val dues = listOf(d(5), null, d(3), d(3), null, d(3), d(9), null, d(5))
        dues.forEachIndexed { i, due -> fixtures.task(project, "할 일 $i", due = due) }

        val whole = tasks.workspaceTaskPage(workspace, all, null, null).tasks
        assertThat(whole.map { it.due })
            .isEqualTo(dues.filterNotNull().sorted() + dues.filter { it == null })
        assertThat(whole.filter { it.due == d(3) }.map { it.taskId }).isSorted

        for (size in 1..4) {
            val walked = mutableListOf<String>()
            var cursor: WorkspaceTaskCursor? = null
            do {
                val page = tasks.workspaceTaskPage(workspace, all, size, cursor)
                assertThat(page.tasks.size).isLessThanOrEqualTo(size)
                walked += page.tasks.map { it.taskId }
                cursor = page.nextCursor
                assertThat(page.hasMore).isEqualTo(cursor != null)
                assertThat(page.totalCount).isEqualTo(dues.size.toLong())
            } while (cursor != null)
            assertThat(walked).describedAs("쪽 크기 $size").isEqualTo(whole.map { it.taskId })
        }
    }

    @Test
    fun `딱 맞게 끝나는 쪽은 뒤에 더 있다고 하지 않는다`() {
        val created = fixtures.workspace()
        val workspace = requireNotNull(created.id)
        val project = requireNotNull(fixtures.project(created).id)
        repeat(3) { fixtures.task(project, "할 일 $it") }

        val page = tasks.workspaceTaskPage(workspace, all, 3, null)

        assertThat(page.tasks).hasSize(3)
        assertThat(page.hasMore).isFalse()
        assertThat(page.nextCursor).isNull()
    }

    @Test
    fun `상태별 개수는 상태를 뺀 거르기 안에서 세고 전체 수는 현재 상태의 수다`() {
        val workspace = fixtures.workspace()
        val wid = requireNotNull(workspace.id)
        val launch = requireNotNull(fixtures.project(workspace, "출시").id)
        val ops = requireNotNull(fixtures.project(workspace, "운영").id)
        repeat(3) { fixtures.task(launch, "진행 $it") }
        fixtures.task(launch, "완료", KnowledgeTaskStatus.COMPLETED)
        fixtures.task(ops, "운영 완료", KnowledgeTaskStatus.COMPLETED)
        fixtures.task(ops, "운영 취소", KnowledgeTaskStatus.CANCELLED)

        val open = tasks.workspaceTaskPage(wid, WorkspaceTaskFilter(status = KnowledgeTaskStatus.OPEN), 2, null)
        assertThat(open.tasks).hasSize(2)
        assertThat(open.hasMore).isTrue()
        assertThat(open.totalCount).isEqualTo(3)
        assertThat(open.counts).isEqualTo(com.heymoa.project.application.dto.TaskStatusCounts(3, 2, 1))

        val inOps = tasks.workspaceTaskPage(
            wid,
            WorkspaceTaskFilter(status = KnowledgeTaskStatus.COMPLETED, projectId = ops),
            10,
            null,
        )
        assertThat(inOps.tasks.map { it.content }).containsExactly("운영 완료")
        assertThat(inOps.totalCount).isEqualTo(1)
        assertThat(inOps.counts).isEqualTo(com.heymoa.project.application.dto.TaskStatusCounts(0, 1, 1))

        // 상태를 안 걸고 전건을 읽으면 행에서 센다. 걸었을 때와 같아야 한다.
        val everything = tasks.workspaceTaskPage(wid, all, null, null)
        assertThat(everything.counts).isEqualTo(com.heymoa.project.application.dto.TaskStatusCounts(3, 2, 1))
        assertThat(everything.totalCount).isEqualTo(6)
    }

    /** 「내 할 일」은 푼 담당이 그 계정인 것이다 — 저장된 USER 와, 라벨이 그 계정으로 풀리는 것. */
    @Test
    fun `내 할 일은 저장된 담당과 라벨이 나로 풀리는 담당을 함께 든다`() {
        val f = fixtures.memberWithNote()
        val other = fixtures.user()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        listOf("S1", "S2", "S3").forEachIndexed { i, label ->
            segments.save(
                TranscriptSegment.create(session, f.noteId, i + 1L, "발언", i * 100L, i * 100L + 99)
                    .apply { assignSpeaker(label) },
            )
        }
        val (mine, theirs) = participants.saveAll(
            listOf(
                NoteParticipant.member(f.noteId, f.userId),
                NoteParticipant.member(f.noteId, requireNotNull(other.id)),
            ),
        )
        labels.save(SpeakerAssignment.create(f.noteId, "S1", mine.id, f.userId))
        labels.save(SpeakerAssignment.create(f.noteId, "S2", theirs.id, f.userId))
        fixtures.task(f.projectId, "저장된 내 것", assignee = Assignee.user(f.userId))
        fixtures.task(f.projectId, "라벨로 내 것", assignee = Assignee.speaker(f.noteId, "S1"))
        fixtures.task(f.projectId, "라벨로 남의 것", assignee = Assignee.speaker(f.noteId, "S2"))
        fixtures.task(f.projectId, "아직 모르는 라벨", assignee = Assignee.speaker(f.noteId, "S3"))
        fixtures.task(f.projectId, "남의 것", assignee = Assignee.user(requireNotNull(other.id)))
        fixtures.task(f.projectId, "담당 없음")

        val found = tasks.workspaceTaskPage(f.workspaceId, WorkspaceTaskFilter(assigneeUserId = f.userId), 10, null)

        assertThat(found.tasks.map { it.content }).containsExactlyInAnyOrder("저장된 내 것", "라벨로 내 것")
        assertThat(found.totalCount).isEqualTo(2)
        assertThat(found.counts.open).isEqualTo(2)
        val noOne = tasks.workspaceTaskPage(
            f.workspaceId,
            WorkspaceTaskFilter(assigneeUserId = "00000000NONE0"),
            null,
            null,
        )
        assertThat(noOne.tasks).isEmpty()
        assertThat(noOne.totalCount).isZero()
    }

    @Test
    fun `필터 조합마다 조건을 모두 만족하는 할 일만 돌려준다`() {
        val workspace = fixtures.workspace()
        val workspaceId = requireNotNull(workspace.id)
        val launch = requireNotNull(fixtures.project(workspace, "출시").id)
        val ops = requireNotNull(fixtures.project(workspace, "운영").id)
        val me = fixtures.user("나")
        val other = fixtures.user("남")
        val meAssignee = Assignee.user(requireNotNull(me.id))
        val day = LocalDate.parse("2026-10-10")
        fixtures.task(launch, "내 것 기한 전", assignee = meAssignee, due = day.minusDays(1))
        fixtures.task(launch, "내 것 기한 후", assignee = meAssignee, due = day.plusDays(1))
        fixtures.task(launch, "남의 것", assignee = Assignee.user(requireNotNull(other.id)), due = day.minusDays(1))
        fixtures.task(ops, "담당 없음 기한 없음")
        fixtures.task(ops, "내 것 완료", KnowledgeTaskStatus.COMPLETED, assignee = meAssignee, due = day.minusDays(2))
        fixtures.task(fixtures.project(fixtures.workspace("남의 팀")).id!!, "다른 워크스페이스", assignee = meAssignee)

        fun found(filter: WorkspaceTaskFilter) =
            tasks.workspaceTaskPage(workspaceId, filter, null, null).tasks.map { it.content }

        assertThat(found(WorkspaceTaskFilter())).hasSize(5)
        assertThat(found(WorkspaceTaskFilter(unassigned = true))).containsExactly("담당 없음 기한 없음")
        assertThat(found(WorkspaceTaskFilter(assigneeUserId = me.id)))
            .containsExactlyInAnyOrder("내 것 기한 전", "내 것 기한 후", "내 것 완료")
        assertThat(found(WorkspaceTaskFilter(dueMissing = true))).containsExactly("담당 없음 기한 없음")
        assertThat(found(WorkspaceTaskFilter(dueBefore = day)))
            .containsExactlyInAnyOrder("내 것 기한 전", "남의 것", "내 것 완료")
        assertThat(
            found(WorkspaceTaskFilter(assigneeUserId = me.id, dueBefore = day, status = KnowledgeTaskStatus.OPEN)),
        ).containsExactly("내 것 기한 전")
        assertThat(found(WorkspaceTaskFilter(projectId = ops, status = KnowledgeTaskStatus.COMPLETED)))
            .containsExactly("내 것 완료")
    }

    /** 외부 에이전트가 만든 할 일(판 1)과, 그 뒤 멤버가 [content] 로 고친 판. */
    private fun agentTask(projectId: String, userId: String, delegationId: String): String {
        val task = fixtures.task(
            projectId,
            "에이전트가 만든 할 일",
            changedBy = userId,
            changeSource = ProjectTaskChangeSource.EXTERNAL_AGENT,
            delegationId = delegationId,
        )
        return requireNotNull(task.id)
    }

    private fun memberRevises(projectId: String, taskId: String, userId: String, content: String) {
        val task = requireNotNull(knowledge.findTask(projectId, taskId))
        task.revise(task.revision, task.values().copy(content = content))
        val saved = knowledge.saveTask(task)
        knowledge.saveTaskRevision(ProjectTaskRevision.byChange(ProjectTaskChangeSource.MEMBER, saved, userId, 1))
    }

    @Test
    fun `이력 판에 외부 에이전트가 바꾼 판만 연결 이름이 실린다`() {
        val f = fixtures.memberWithNote()
        val connection = fixtures.oauthDelegation(f.userId, f.workspaceId, name = "노트북의 Claude Code")
        val taskId = agentTask(f.projectId, f.userId, requireNotNull(connection.id))
        memberRevises(f.projectId, taskId, f.userId, "멤버가 고친 할 일")

        val revisions = tasks.revisions(f.projectId, taskId)

        assertThat(revisions.map { it.changeSource })
            .containsExactly(ProjectTaskChangeSource.EXTERNAL_AGENT, ProjectTaskChangeSource.MEMBER)
        assertThat(revisions[0].connection?.delegationId).isEqualTo(connection.id)
        assertThat(revisions[0].connection?.name).isEqualTo("노트북의 Claude Code")
        assertThat(revisions[1].connection).isNull()
    }

    @Test
    fun `목록은 지금 판이 외부 에이전트 변경인 할 일에만 연결 이름을 싣고 멤버가 고치면 뺀다`() {
        val f = fixtures.memberWithNote()
        val connection = fixtures.oauthDelegation(f.userId, f.workspaceId, name = "노트북의 Claude Code")
        val byAgent = agentTask(f.projectId, f.userId, requireNotNull(connection.id))
        val revised = agentTask(f.projectId, f.userId, requireNotNull(connection.id))
        memberRevises(f.projectId, revised, f.userId, "멤버가 고친 할 일")
        val byMember = requireNotNull(fixtures.task(f.projectId, "멤버가 만든 할 일").id)

        val inProject = tasks.tasks(f.projectId).associateBy { it.taskId }
        val inWorkspace = tasks.workspaceTaskPage(f.workspaceId, all, null, null).tasks.associateBy { it.taskId }

        listOf(inProject, inWorkspace).forEach { found ->
            assertThat(found.getValue(byAgent).externalAgentChange?.connectionName).isEqualTo("노트북의 Claude Code")
            assertThat(found.getValue(byAgent).externalAgentChange?.changedAt).isNotNull()
            assertThat(found.getValue(revised).externalAgentChange).isNull()
            assertThat(found.getValue(byMember).externalAgentChange).isNull()
        }
    }
}
