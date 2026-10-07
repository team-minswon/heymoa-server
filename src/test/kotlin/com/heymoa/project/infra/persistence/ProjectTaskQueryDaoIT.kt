package com.heymoa.project.infra.persistence

import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.application.ProjectTaskQueryDao
import com.heymoa.project.application.dto.ProjectTaskFilter
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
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
class ProjectTaskQueryDaoIT(private val tasks: ProjectTaskQueryDao, private val fixtures: Fixtures) :
    AbstractIntegrationTest() {
    @Test
    fun `워크스페이스의 할 일을 프로젝트를 가로질러 조회하고 프로젝트 이름을 싣는다`() {
        val workspace = fixtures.workspace()
        val launch = fixtures.project(workspace, "출시")
        val ops = fixtures.project(workspace, "운영")
        val otherWorkspace = fixtures.workspace("남의 팀")
        fixtures.task(requireNotNull(launch.id), "배포 체크리스트")
        fixtures.task(requireNotNull(ops.id), "알람 정리")
        fixtures.task(requireNotNull(fixtures.project(otherWorkspace).id), "남의 할 일")

        val found = tasks.workspaceTasks(requireNotNull(workspace.id))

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

        fun found(filter: ProjectTaskFilter) = tasks.filteredTasks(workspaceId, filter).map { it.content }

        assertThat(found(ProjectTaskFilter())).hasSize(5)
        assertThat(found(ProjectTaskFilter(unassigned = true))).containsExactly("담당 없음 기한 없음")
        assertThat(found(ProjectTaskFilter(assigneeUserId = me.id)))
            .containsExactlyInAnyOrder("내 것 기한 전", "내 것 기한 후", "내 것 완료")
        assertThat(found(ProjectTaskFilter(dueMissing = true))).containsExactly("담당 없음 기한 없음")
        assertThat(found(ProjectTaskFilter(dueBefore = day))).containsExactlyInAnyOrder("내 것 기한 전", "남의 것", "내 것 완료")
        assertThat(found(ProjectTaskFilter(assigneeUserId = me.id, dueBefore = day, status = KnowledgeTaskStatus.OPEN)))
            .containsExactly("내 것 기한 전")
        assertThat(found(ProjectTaskFilter(projectId = ops, status = KnowledgeTaskStatus.COMPLETED)))
            .containsExactly("내 것 완료")
    }
}
