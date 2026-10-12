package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentApprovalExecutionRepository
import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.AgentApprovalExecution
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.application.GetProjectTasksService
import com.heymoa.project.application.UpdateProjectTaskService
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.project.domain.ProjectTask
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.LiveTurn
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.restassured.response.ValidatableResponse
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import java.time.Instant

class InternalProjectAgentControllerApiTest(
    private val fixtures: Fixtures,
    private val turns: AgentChatTurnRepository,
    private val updateTask: UpdateProjectTaskService,
    private val getTasks: GetProjectTasksService,
    private val executions: AgentApprovalExecutionRepository,
    private val approvals: ToolApprovalRepository,
) : AbstractApiTest() {
    @Test
    fun `살아 있는 턴의 주인은 프로젝트의 할 일을 읽는다`() {
        val t = fixtures.liveTurn()
        val taskId = requireNotNull(fixtures.task(t.f.projectId, "배포 체크리스트").id)

        read(t.workspaceId, t.f.projectId, t.userId, t.turnId)
            .statusCode(200)
            .body("data.tasks[0].taskId", equalTo(taskId))
    }

    @Test
    fun `끝난 턴으로는 할 일을 읽지 못한다`() {
        val t = fixtures.liveTurn()
        turns.settle(t.turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        read(t.workspaceId, t.f.projectId, t.userId, t.turnId)
            .statusCode(404)
            .body("error.code", equalTo("AGENT_CHAT_TURN_NOT_FOUND"))
    }

    @Test
    fun `남의 턴으로는 할 일을 읽지 못한다`() {
        val t = fixtures.liveTurn()
        val other = fixtures.addMember(t.f.workspace)

        read(t.workspaceId, t.f.projectId, requireNotNull(other.id), t.turnId)
            .statusCode(404)
            .body("error.code", equalTo("AGENT_CHAT_TURN_NOT_FOUND"))
    }

    @Test
    fun `남의 턴으로는 회의 간 연결을 읽지 못한다`() {
        val t = fixtures.liveTurn()
        val other = fixtures.addMember(t.f.workspace)

        given().header("X-Internal-Token", "test-internal-token")
            .queryParam("requestedBy", requireNotNull(other.id))
            .queryParam("turnId", t.turnId)
            .get("/internal/v1/projects/{projectId}/meeting-links", t.f.projectId)
            .then()
            .statusCode(404)
            .body("error.code", equalTo("AGENT_CHAT_TURN_NOT_FOUND"))
    }

    @Test
    fun `같은 승인으로 할 일 생성을 두 번 보내도 할 일은 하나만 생기고 같은 응답을 받는다`() {
        val t = fixtures.liveTurn()
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASK_CREATE)

        val first = create(t, approvalId).statusCode(201).body("data.target.kind", equalTo("TASK"))
            .extract().path<String>("data.target.id")
        create(t, approvalId).statusCode(201).body("data.target.id", equalTo(first))

        assertThat(getTasks(t.userId, t.workspaceId, t.f.projectId).map { it.taskId }).containsExactly(first)
    }

    @Test
    fun `승인 뒤 사람이 내용을 고쳐도 에이전트는 담당만 바꾸고 사람의 내용은 남는다`() {
        val t = fixtures.liveTurn()
        val task = fixtures.task(t.f.projectId, "처음 내용")
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASK_UPDATE)
        humanEdit(t, task, content = "사람이 고친 내용")

        patch(t, task, approvalId, """{"assignee":{"value":{"type":"USER","id":"${t.userId}"},"before":null}}""")
            .statusCode(200)
            .body("data.data.content", equalTo("사람이 고친 내용"))
            .body("data.data.assignee.id", equalTo(t.userId))
            .body("data.target.kind", equalTo("TASK"))
            .body("data.overwritten", empty<String>())

        val saved = getTasks(t.userId, t.workspaceId, t.f.projectId).single()
        assertThat(saved.content).isEqualTo("사람이 고친 내용")
        assertThat((saved.assignee as ResolvedAssignee.Person).id).isEqualTo(t.userId)
    }

    @Test
    fun `승인 뒤 사람이 같은 필드를 고쳤으면 에이전트 값으로 덮고 그 필드를 알린다`() {
        val t = fixtures.liveTurn()
        val task = fixtures.task(t.f.projectId, "할 일")
        val other = requireNotNull(fixtures.addMember(t.f.workspace).id)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASK_UPDATE)
        humanEdit(t, task, assignee = Assignee.user(other))

        patch(t, task, approvalId, """{"assignee":{"value":{"type":"USER","id":"${t.userId}"},"before":null}}""")
            .statusCode(200)
            .body("data.data.assignee.id", equalTo(t.userId))
            .body("data.overwritten", contains("assignee"))

        val saved = getTasks(t.userId, t.workspaceId, t.f.projectId).single()
        assertThat((saved.assignee as ResolvedAssignee.Person).id).isEqualTo(t.userId)
    }

    @Test
    fun `담당으로 지정할 수 없는 사람이면 공개 경로와 같은 코드로 거절한다`() {
        val t = fixtures.liveTurn()
        val task = fixtures.task(t.f.projectId, "할 일")
        val outsider = requireNotNull(fixtures.user().id)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASK_UPDATE)

        patch(t, task, approvalId, """{"assignee":{"value":{"type":"USER","id":"$outsider"},"before":null}}""")
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
    }

    @Test
    fun `할 일 일괄 수정은 한 항목이 권한으로 거절돼도 나머지를 반영하고 항목별 결과와 실행 기록을 남긴다`() {
        val t = fixtures.liveTurn()
        val first = requireNotNull(fixtures.task(t.f.projectId, CARD_CONTENT).id)
        val foreign = fixtures.foreignTask()
        val third = requireNotNull(fixtures.task(t.f.projectId, CARD_CONTENT).id)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASKS_BATCH_UPDATE)
        val body = batchPatchBody(
            t.f.projectId to first,
            requireNotNull(foreign.projectId) to requireNotNull(foreign.id),
            t.f.projectId to third,
        )

        batchPatch(t, approvalId, body)
            .statusCode(200)
            .body("data.items.status", contains(200, 403, 200))
            .body("data.items[0].body.data.target.id", equalTo(first))
            .body("data.items[0].body.data.overwritten", empty<String>())
            .body("data.items[1].body.error.code", equalTo("AGENT_SCOPE_DENIED"))
            .body("data.items[2].body.data.data.content", equalTo("에이전트가 바꾼 내용"))

        assertThat(contents(t)).containsEntry(first, "에이전트가 바꾼 내용").containsEntry(third, "에이전트가 바꾼 내용")
        assertThat(listOf("0", "1", "2").map { executions.find(approvalId, it)?.statusCode })
            .containsExactly(200, 403, 200)
    }

    @Test
    fun `같은 승인으로 할 일 일괄 수정을 다시 보내면 끝난 항목을 다시 반영하지 않고 같은 결과를 돌려준다`() {
        val t = fixtures.liveTurn()
        val taskId = requireNotNull(fixtures.task(t.f.projectId, CARD_CONTENT).id)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASKS_BATCH_UPDATE)
        val body = batchPatchBody(t.f.projectId to taskId)

        val first = batchPatch(t, approvalId, body).statusCode(200).extract().path<Any>("data")
        humanEditContent(t, taskId, "사람이 다시 고친 내용")
        val second = batchPatch(t, approvalId, body).statusCode(200).extract().path<Any>("data")

        assertThat(second).isEqualTo(first)
        assertThat(contents(t)).containsEntry(taskId, "사람이 다시 고친 내용")
    }

    @Test
    fun `같은 승인으로 할 일 일괄 생성을 다시 보내도 할 일은 항목 수만큼만 생긴다`() {
        val t = fixtures.liveTurn()
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASKS_BATCH_CREATE)
        val body = batchCreateBody(t.f.projectId, "첫째", "둘째")

        val first = batchCreate(t, approvalId, body)
            .statusCode(200)
            .body("data.items.status", contains(201, 201))
            .body("data.items.body.data.target.kind", contains("TASK", "TASK"))
            .extract().path<Any>("data")
        val second = batchCreate(t, approvalId, body).statusCode(200).extract().path<Any>("data")

        assertThat(second).isEqualTo(first)
        assertThat(contents(t).values).containsExactlyInAnyOrder("첫째", "둘째")
    }

    @Test
    fun `같은 승인으로 항목을 더한 일괄 수정을 보내면 거절하고 더한 항목은 반영하지 않는다`() {
        val t = fixtures.liveTurn()
        val first = requireNotNull(fixtures.task(t.f.projectId, CARD_CONTENT).id)
        val extra = requireNotNull(fixtures.task(t.f.projectId, CARD_CONTENT).id)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASKS_BATCH_UPDATE)
        batchPatch(t, approvalId, batchPatchBody(t.f.projectId to first)).statusCode(200)

        batchPatch(t, approvalId, batchPatchBody(t.f.projectId to first, t.f.projectId to extra))
            .statusCode(403)
            .body("error.code", equalTo("AGENT_APPROVAL_INVALID"))

        assertThat(contents(t)).containsEntry(extra, CARD_CONTENT)
        assertThat(executions.find(approvalId, "1")).isNull()
    }

    @Test
    fun `같은 승인으로 항목을 바꾼 일괄 수정을 보내면 거절하고 바꾼 항목은 반영하지 않는다`() {
        val t = fixtures.liveTurn()
        val first = requireNotNull(fixtures.task(t.f.projectId, CARD_CONTENT).id)
        val other = requireNotNull(fixtures.task(t.f.projectId, CARD_CONTENT).id)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASKS_BATCH_UPDATE)
        batchPatch(t, approvalId, batchPatchBody(t.f.projectId to first)).statusCode(200)

        batchPatch(t, approvalId, batchPatchBody(t.f.projectId to other))
            .statusCode(403)
            .body("error.code", equalTo("AGENT_APPROVAL_INVALID"))

        assertThat(contents(t)).containsEntry(other, CARD_CONTENT)
    }

    @Test
    fun `같은 승인을 다른 경로에 보내면 거절한다`() {
        val t = fixtures.liveTurn()
        val task = fixtures.task(t.f.projectId, CARD_CONTENT)
        val other = fixtures.task(t.f.projectId, CARD_CONTENT)
        val batchApproval = fixtures.toolApproval(t, AgentWriteOperation.TASKS_BATCH_UPDATE)
        val singleApproval = fixtures.toolApproval(t, AgentWriteOperation.TASK_UPDATE)
        val change = """{"content":{"value":"에이전트가 바꾼 내용","before":"$CARD_CONTENT"}}"""
        batchPatch(t, batchApproval, batchPatchBody(t.f.projectId to requireNotNull(task.id))).statusCode(200)
        patch(t, task, singleApproval, change).statusCode(200)

        batchCreate(t, batchApproval, batchCreateBody(t.f.projectId, "다른 경로"))
            .statusCode(403)
            .body("error.code", equalTo("AGENT_APPROVAL_INVALID"))
        patch(t, other, singleApproval, change)
            .statusCode(403)
            .body("error.code", equalTo("AGENT_APPROVAL_INVALID"))

        assertThat(contents(t)).containsEntry(requireNotNull(other.id), CARD_CONTENT).hasSize(2)
    }

    @Test
    fun `할 일 일괄 수정에 같은 할 일이 두 번 오면 아무것도 반영하지 않고 잘못된 요청이다`() {
        val t = fixtures.liveTurn()
        val task = requireNotNull(fixtures.task(t.f.projectId, CARD_CONTENT).id)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASKS_BATCH_UPDATE)

        batchPatch(t, approvalId, batchPatchBody(t.f.projectId to task, t.f.projectId to task))
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))

        assertThat(contents(t)).containsEntry(task, CARD_CONTENT)
        assertThat(executions.find(approvalId, "0")).isNull()
    }

    @Test
    fun `일괄 쓰기 항목이 상한을 넘으면 아무것도 만들지 않고 잘못된 요청이다`() {
        val t = fixtures.liveTurn()
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASKS_BATCH_CREATE)
        val body = batchCreateBody(t.f.projectId, *Array(51) { "할 일 $it" })

        batchCreate(t, approvalId, body)
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
            .body("error.details[0].field", equalTo("items"))

        assertThat(contents(t)).isEmpty()
        assertThat(executions.find(approvalId, "0")).isNull()
    }

    @Test
    fun `노트 카드 턴에서 다른 프로젝트의 할 일 수정은 범위 밖으로 거절하고 할 일을 바꾸지 않는다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val other = requireNotNull(fixtures.project(t.f.workspace, "다른 프로젝트").id)
        val task = fixtures.task(other, CARD_CONTENT)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASK_UPDATE)

        patch(t, task, approvalId, CHANGE).statusCode(403).body("error.code", equalTo("AGENT_SCOPE_DENIED"))

        assertThat(getTasks(t.userId, t.workspaceId, other).single().content).isEqualTo(CARD_CONTENT)
        assertThat(executions.find(approvalId, AgentApprovalExecution.SINGLE_ITEM_KEY)).isNull()
    }

    @Test
    fun `노트 카드 턴은 그 노트가 속한 프로젝트의 할 일을 바꾼다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val task = fixtures.task(t.f.projectId, CARD_CONTENT)

        patch(t, task, fixtures.toolApproval(t, AgentWriteOperation.TASK_UPDATE), CHANGE).statusCode(200)

        assertThat(contents(t)).containsEntry(requireNotNull(task.id), "에이전트가 바꾼 내용")
    }

    @Test
    fun `프로젝트 카드 턴은 그 프로젝트에 할 일을 만든다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.PROJECT)

        create(t, fixtures.toolApproval(t, AgentWriteOperation.TASK_CREATE)).statusCode(201)

        assertThat(contents(t).values).containsExactly("에이전트가 만든 할 일")
    }

    @Test
    fun `카드가 없는 턴은 워크스페이스의 다른 프로젝트 할 일도 바꾼다`() {
        val t = fixtures.liveTurn()
        val other = requireNotNull(fixtures.project(t.f.workspace, "다른 프로젝트").id)
        val task = fixtures.task(other, CARD_CONTENT)

        patch(t, task, fixtures.toolApproval(t, AgentWriteOperation.TASK_UPDATE), CHANGE).statusCode(200)

        assertThat(getTasks(t.userId, t.workspaceId, other).single().content).isEqualTo("에이전트가 바꾼 내용")
    }

    @Test
    fun `할 일 일괄 수정에 범위 밖 항목이 섞이면 그 항목만 범위 밖으로 실패하고 나머지는 반영한다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val first = requireNotNull(fixtures.task(t.f.projectId, CARD_CONTENT).id)
        val other = requireNotNull(fixtures.project(t.f.workspace, "다른 프로젝트").id)
        val outside = requireNotNull(fixtures.task(other, CARD_CONTENT).id)
        val third = requireNotNull(fixtures.task(t.f.projectId, CARD_CONTENT).id)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASKS_BATCH_UPDATE)

        batchPatch(t, approvalId, batchPatchBody(t.f.projectId to first, other to outside, t.f.projectId to third))
            .statusCode(200)
            .body("data.items.status", contains(200, 403, 200))
            .body("data.items[1].body.error.code", equalTo("AGENT_SCOPE_DENIED"))

        assertThat(contents(t)).containsEntry(first, "에이전트가 바꾼 내용").containsEntry(third, "에이전트가 바꾼 내용")
        assertThat(getTasks(t.userId, t.workspaceId, other).single().content).isEqualTo(CARD_CONTENT)
    }

    @Test
    fun `카드 턴의 프로젝트 목록과 워크스페이스 할 일 목록과 검색은 범위 안 프로젝트만 돌려준다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val inside = requireNotNull(fixtures.task(t.f.projectId, "범위 안").id)
        val other = requireNotNull(fixtures.project(t.f.workspace, "다른 프로젝트").id)
        fixtures.task(other, "범위 밖")

        listRead(t, "/projects").statusCode(200).body("data.projects.projectId", contains(t.f.projectId))
        listRead(t, "/tasks").statusCode(200).body("data.tasks.taskId", contains(inside))
        listRead(t, "/tasks/search").statusCode(200).body("data.tasks.taskId", contains(inside))
        listRead(t, "/tasks/search", "projectId" to other).statusCode(200).body("data.tasks", empty<Any>())
    }

    @Test
    fun `노트 카드 턴은 목록에 보이는 그 노트의 프로젝트를 상세로도 읽고 다른 프로젝트 상세는 읽지 못한다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val other = requireNotNull(fixtures.project(t.f.workspace, "다른 프로젝트").id)

        listRead(t, "/projects").statusCode(200).body("data.projects.projectId", contains(t.f.projectId))
        listRead(t, "/projects/${t.f.projectId}").statusCode(200).body("data.projectId", equalTo(t.f.projectId))
        listRead(t, "/projects/$other").statusCode(403).body("error.code", equalTo("AGENT_SCOPE_DENIED"))
    }

    @Test
    fun `카드가 없는 턴의 워크스페이스 할 일 목록은 모든 프로젝트를 돌려준다`() {
        val t = fixtures.liveTurn()
        val inside = requireNotNull(fixtures.task(t.f.projectId, "첫 프로젝트").id)
        val outside = requireNotNull(fixtures.task(requireNotNull(fixtures.project(t.f.workspace, "둘째").id), "둘째").id)

        listRead(t, "/tasks").statusCode(200).body("data.tasks.taskId", containsInAnyOrder(inside, outside))
    }

    @Test
    fun `카드가 없는 턴도 다른 워크스페이스의 프로젝트 목록과 상세는 읽지 못한다`() {
        val t = fixtures.liveTurn()
        val other = fixtures.memberWithNote(user = t.f.user)

        listRead(t, "/projects", workspaceId = other.workspaceId)
            .statusCode(403)
            .body("error.code", equalTo("AGENT_SCOPE_DENIED"))
        listRead(t, "/projects/${other.projectId}", workspaceId = other.workspaceId)
            .statusCode(403)
            .body("error.code", equalTo("AGENT_SCOPE_DENIED"))
    }

    @Test
    fun `카드가 없는 턴도 다른 워크스페이스의 할 일은 바꾸지 못하고 승인을 묶지 않는다`() {
        val t = fixtures.liveTurn()
        val other = fixtures.memberWithNote(user = t.f.user)
        val task = fixtures.task(other.projectId, CARD_CONTENT)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASK_UPDATE)

        patch(t, task, approvalId, CHANGE).statusCode(403).body("error.code", equalTo("AGENT_SCOPE_DENIED"))

        assertThat(getTasks(t.userId, other.workspaceId, other.projectId).single().content).isEqualTo(CARD_CONTENT)
        assertThat(approvals.findById(approvalId)?.requestHash).isNull()
    }

    @Test
    fun `카드가 없는 턴의 할 일 일괄 수정에 다른 워크스페이스 항목이 섞이면 그 항목만 거절하고 나머지는 반영한다`() {
        val t = fixtures.liveTurn()
        val other = fixtures.memberWithNote(user = t.f.user)
        val first = requireNotNull(fixtures.task(t.f.projectId, CARD_CONTENT).id)
        val outside = requireNotNull(fixtures.task(other.projectId, CARD_CONTENT).id)
        val third = requireNotNull(fixtures.task(t.f.projectId, CARD_CONTENT).id)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASKS_BATCH_UPDATE)

        batchPatch(
            t,
            approvalId,
            batchPatchBody(
                t.f.projectId to first,
                other.projectId to outside,
                t.f.projectId to third,
            ),
        )
            .statusCode(200)
            .body("data.items.status", contains(200, 403, 200))
            .body("data.items[1].body.error.code", equalTo("AGENT_SCOPE_DENIED"))

        assertThat(contents(t)).containsEntry(first, "에이전트가 바꾼 내용").containsEntry(third, "에이전트가 바꾼 내용")
        assertThat(getTasks(t.userId, other.workspaceId, other.projectId).single().content).isEqualTo(CARD_CONTENT)
    }

    @Test
    fun `할 일 일괄 수정의 경로 워크스페이스가 대화 워크스페이스가 아니면 요청 전체를 거절하고 승인을 묶지 않는다`() {
        val t = fixtures.liveTurn()
        val other = fixtures.memberWithNote(user = t.f.user)
        val task = requireNotNull(fixtures.task(t.f.projectId, CARD_CONTENT).id)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.TASKS_BATCH_UPDATE)

        batchPatch(t, approvalId, batchPatchBody(t.f.projectId to task), workspaceId = other.workspaceId)
            .statusCode(403)
            .body("error.code", equalTo("AGENT_SCOPE_DENIED"))

        assertThat(contents(t)).containsEntry(task, CARD_CONTENT)
        assertThat(approvals.findById(approvalId)?.requestHash).isNull()
    }

    private fun humanEdit(
        t: LiveTurn,
        task: ProjectTask,
        content: String = task.content,
        assignee: Assignee? = task.assignee,
    ) {
        val taskId = requireNotNull(task.id)
        val command = UpdateProjectTaskCommand(
            t.userId,
            t.workspaceId,
            t.f.projectId,
            taskId,
            task.revision,
            content,
            KnowledgeTaskStatus.OPEN,
            assignee,
            null,
        )
        updateTask(command)
    }

    private fun humanEditContent(t: LiveTurn, taskId: String, content: String) {
        val task = getTasks(t.userId, t.workspaceId, t.f.projectId).single { it.taskId == taskId }
        val command = UpdateProjectTaskCommand(
            t.userId,
            t.workspaceId,
            t.f.projectId,
            taskId,
            task.revision,
            content,
            task.taskStatus,
            null,
            task.due,
        )
        updateTask(command)
    }

    private fun contents(t: LiveTurn): Map<String, String> =
        getTasks(t.userId, t.workspaceId, t.f.projectId).associate { it.taskId to it.content }

    /** 항목마다 내용을 [CARD_CONTENT] 에서 「에이전트가 바꾼 내용」으로 바꿉니다. */
    private fun batchPatchBody(vararg targets: Pair<String, String>): String = targets.joinToString(
        prefix = """{"items":[""",
        postfix = "]}",
    ) { (projectId, taskId) ->
        """{"projectId":"$projectId","taskId":"$taskId",""" +
            """"changes":{"content":{"value":"에이전트가 바꾼 내용","before":"$CARD_CONTENT"}}}"""
    }

    private fun batchCreateBody(projectId: String, vararg contents: String): String =
        contents.joinToString(prefix = """{"items":[""", postfix = "]}") {
            """{"projectId":"$projectId","task":{"content":"$it"}}"""
        }

    private fun batchPatch(
        t: LiveTurn,
        approvalId: String,
        body: String,
        workspaceId: String = t.workspaceId,
    ): ValidatableResponse =
        write(t, approvalId).body(body).patch("/internal/v1/workspaces/{workspaceId}/tasks/batch", workspaceId).then()

    private fun batchCreate(t: LiveTurn, approvalId: String, body: String): ValidatableResponse =
        write(t, approvalId).body(body).post("/internal/v1/workspaces/{workspaceId}/tasks/batch", t.workspaceId).then()

    private fun create(t: LiveTurn, approvalId: String): ValidatableResponse = write(t, approvalId)
        .body("""{"content":"에이전트가 만든 할 일"}""")
        .post("/internal/v1/workspaces/{workspaceId}/projects/{projectId}/tasks", t.workspaceId, t.f.projectId)
        .then()

    private fun patch(t: LiveTurn, task: ProjectTask, approvalId: String, body: String): ValidatableResponse =
        write(t, approvalId)
            .body(body)
            .put(
                "/internal/v1/workspaces/{workspaceId}/projects/{projectId}/tasks/{taskId}",
                t.workspaceId,
                task.projectId,
                requireNotNull(task.id),
            )
            .then()

    private fun write(t: LiveTurn, approvalId: String) = given().header("X-Internal-Token", "test-internal-token")
        .contentType(ContentType.JSON)
        .queryParam("approvalId", approvalId)
        .queryParam("requestedBy", t.userId)

    private fun read(workspaceId: String, projectId: String, requestedBy: String, turnId: String): ValidatableResponse =
        given().header("X-Internal-Token", "test-internal-token")
            .queryParam("requestedBy", requestedBy)
            .queryParam("turnId", turnId)
            .get("/internal/v1/workspaces/{workspaceId}/projects/{projectId}/tasks", workspaceId, projectId)
            .then()

    private fun listRead(
        t: LiveTurn,
        path: String,
        vararg params: Pair<String, String>,
        workspaceId: String = t.workspaceId,
    ): ValidatableResponse = given().header("X-Internal-Token", "test-internal-token")
        .queryParam("requestedBy", t.userId)
        .queryParam("turnId", t.turnId)
        .queryParams(params.toMap())
        .get("/internal/v1/workspaces/{workspaceId}$path", workspaceId)
        .then()

    private companion object {
        const val CARD_CONTENT = "카드에 보인 내용"
        const val CHANGE = """{"content":{"value":"에이전트가 바꾼 내용","before":"$CARD_CONTENT"}}"""
    }
}
