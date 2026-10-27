package com.heymoa.project.application

import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.application.GetAgentTasksService.AssigneeQuery
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.WorkspaceTaskCursor
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.LocalDate

class GetAgentTasksServiceIT(
    private val service: GetAgentTasksService,
    private val clock: Clock,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private fun query(assignee: AssigneeQuery? = null, overdue: Boolean = false, projectId: String? = null) =
        GetAgentTasksService.Query(projectId, null, assignee, null, false, overdue)

    @Test
    fun `me 는 요청자이고 overdue 는 오늘 이전 기한의 미완료만이다`() {
        val workspace = fixtures.workspace()
        val me = fixtures.user("나")
        fixtures.member(workspace, me)
        val project = requireNotNull(fixtures.project(workspace).id)
        val mine = Assignee.user(requireNotNull(me.id))
        val today = LocalDate.now(clock.withZone(SERVICE_ZONE))
        fixtures.task(project, "지난 내 것", assignee = mine, due = today.minusDays(1))
        fixtures.task(project, "오늘 내 것", assignee = mine, due = today)
        fixtures.task(
            project,
            "지난 남의 것",
            assignee = Assignee.user(requireNotNull(fixtures.user("남").id)),
            due = today.minusDays(1),
        )

        val workspaceId = requireNotNull(workspace.id)
        fun contents(q: GetAgentTasksService.Query): List<String> =
            service(me.id!!, workspaceId, q).tasks.map(ProjectTaskResult::content)

        assertThat(contents(query(assignee = AssigneeQuery.Me))).containsExactlyInAnyOrder("지난 내 것", "오늘 내 것")
        assertThat(contents(query(assignee = AssigneeQuery.Me, overdue = true))).containsExactly("지난 내 것")
        assertThat(contents(query(overdue = true))).containsExactlyInAnyOrder("지난 내 것", "지난 남의 것")
    }

    /** 「내 할 일」은 화면과 같은 규칙입니다 — 회의 라벨 담당이 나로 풀리면 듭니다(APP-1049 결정). */
    @Test
    fun `me 는 회의 라벨이 나로 풀리는 할 일도 든다`() {
        val f = fixtures.memberWithNote()
        fixtures.task(f.projectId, "라벨 담당", assignee = fixtures.speakerLabelResolvedTo(f))
        fixtures.task(f.projectId, "담당 없음")

        val found = service(f.userId, f.workspaceId, query(AssigneeQuery.Me)).tasks.map(ProjectTaskResult::content)

        assertThat(found).containsExactly("라벨 담당")
    }

    /** 외부 에이전트는 화면 할 일 목록과 같은 순서·커서로 쪽을 넘긴다. 다른 범위의 커서는 앞쪽을 조용히 건너뛰므로 거절한다. */
    @Test
    fun `쪽 크기와 커서로 이어 읽으면 빠짐도 겹침도 없고 다른 프로젝트의 커서는 거절한다`() {
        val f = fixtures.memberWithNote()
        val today = LocalDate.now(clock.withZone(SERVICE_ZONE))
        fixtures.task(f.projectId, "내일", due = today.plusDays(1))
        fixtures.task(f.projectId, "모레", due = today.plusDays(2))
        fixtures.task(f.projectId, "기한 없음")
        val foreign = requireNotNull(fixtures.task(requireNotNull(fixtures.project(f.workspace, "다른").id), "남의 일").id)
        val scoped = query(projectId = f.projectId)

        val first = service(f.userId, f.workspaceId, scoped, limit = 2)
        val rest = service(f.userId, f.workspaceId, scoped, limit = 2, after = first.nextCursor)

        assertThat((first.tasks + rest.tasks).map(ProjectTaskResult::content)).containsExactly("내일", "모레", "기한 없음")
        assertThat(first.hasMore).isTrue()
        assertThat(rest.hasMore).isFalse()
        assertThatThrownBy {
            service(f.userId, f.workspaceId, scoped, limit = 2, after = WorkspaceTaskCursor(null, foreign))
        }
            .isInstanceOf(ProjectKnowledgePageInvalidException::class.java)
    }

    @Test
    fun `멤버가 아니면 거절하고 다른 워크스페이스의 프로젝트는 찾을 수 없다`() {
        val workspace = fixtures.workspace()
        val me = fixtures.user("나")
        val outsider = fixtures.user("외부")
        fixtures.member(workspace, me)
        val foreign = requireNotNull(fixtures.project(fixtures.workspace("남의 팀")).id)
        val workspaceId = requireNotNull(workspace.id)

        assertThatThrownBy {
            service(outsider.id!!, workspaceId, query())
        }.isInstanceOf(WorkspaceNotFoundException::class.java)
        assertThatThrownBy { service(me.id!!, workspaceId, query(projectId = foreign)) }
            .isInstanceOf(ProjectNotFoundException::class.java)
    }
}
