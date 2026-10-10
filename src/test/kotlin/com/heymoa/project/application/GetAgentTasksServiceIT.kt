package com.heymoa.project.application

import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.application.GetAgentTasksService.AssigneeQuery
import com.heymoa.project.application.dto.ProjectTaskResult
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
            service(me.id!!, workspaceId, q).map(ProjectTaskResult::content)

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

        val found = service(f.userId, f.workspaceId, query(AssigneeQuery.Me)).map(ProjectTaskResult::content)

        assertThat(found).containsExactly("라벨 담당")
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
