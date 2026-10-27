package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.CreateAgentDelegationService
import com.heymoa.project.application.UpdateProjectTaskService
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.mcp.McpTestClient
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode

/** 외부 에이전트의 할 일 쓰기 도구(APP-1461). 화면과 같은 저장소에 쓰고, 읽은 판이 지금 판일 때만 고친다. */
class TaskToolsApiTest(
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val updateProjectTaskService: UpdateProjectTaskService,
    private val mcp: McpTestClient,
    private val fixtures: Fixtures,
) : AbstractApiTest() {
    @Test
    fun `할 일 변경을 허용하지 않은 연결은 쓰기 도구를 실행 전에 거절하고 아무것도 만들지 않는다`() {
        val f = fixtures.memberWithNote()
        val connection = connect(f, allowTaskChanges = false)

        val response = mcp.json(
            mcp.callTool(connection.token, "create_tasks", mapOf("items" to listOf(create(f.projectId, "몰래 만든 일")))),
        )

        assertThat(response.at("/result/isError").asBoolean()).isTrue()
        assertThat(response.at("/result/content/0/text").asString()).contains("허용하지 않았습니다")
        assertThat(screenTasks(f).map { it["content"] }).doesNotContain("몰래 만든 일")
    }

    @Test
    fun `만들고 완료로 바꾸면 화면에 바로 보이고 출처와 판 이력이 외부 에이전트와 그 위임이다`() {
        val f = fixtures.memberWithNote()
        val connection = connect(f)

        val created = call(
            connection.token,
            "create_tasks",
            "items" to listOf(create(f.projectId, "배포 체크리스트", assignee = "me", due = "2026-11-30")),
        ).at("/results/0")
        val taskId = created["taskId"].asString()
        val completed = call(
            connection.token,
            "update_tasks",
            "items" to listOf(
                mapOf(
                    "projectId" to f.projectId,
                    "taskId" to taskId,
                    "revision" to created["revision"].asLong(),
                    "status" to "COMPLETED",
                ),
            ),
        ).at("/results/0")

        assertThat(created["ok"].asBoolean()).isTrue()
        assertThat(completed["ok"].asBoolean()).isTrue()
        assertThat(completed["revision"].asLong()).isEqualTo(created["revision"].asLong() + 1)
        val shown = screenTasks(f).single { it["taskId"] == taskId }
        assertThat(shown["taskStatus"]).isEqualTo("COMPLETED")
        assertThat(shown["content"]).isEqualTo("배포 체크리스트")
        assertThat(shown["due"]).isEqualTo("2026-11-30")
        assertThat((shown["assignee"] as Map<*, *>)["id"]).isEqualTo(f.userId)
        val listed = call(connection.token, "list_open_tasks", "status" to "COMPLETED").at("/tasks").toList()
            .single { it["itemId"].asString() == taskId }
        assertThat(listed.at("/source/revisionBy").asString()).isEqualTo("EXTERNAL_AGENT")
        assertThat(fixtures.changeSources(taskId)).containsExactly("EXTERNAL_AGENT", "EXTERNAL_AGENT")
        assertThat(fixtures.revisionDelegations(taskId))
            .containsExactly(connection.delegationId, connection.delegationId)
    }

    @Test
    fun `에이전트가 읽은 뒤 멤버가 고치면 그 항목만 판 충돌로 거절하고 멤버 값이 남는다`() {
        val f = fixtures.memberWithNote()
        val connection = connect(f)
        val raced = requireNotNull(fixtures.task(f.projectId, "멤버가 고칠 일").id)
        val other = requireNotNull(fixtures.task(f.projectId, "에이전트가 고칠 일").id)
        updateProjectTaskService(
            UpdateProjectTaskCommand(f.userId, f.workspaceId, f.projectId, raced, 1, "멤버가 고친 내용", OPEN, null, null),
        )

        val results = call(
            connection.token,
            "update_tasks",
            "items" to listOf(
                mapOf("projectId" to f.projectId, "taskId" to raced, "revision" to 1, "content" to "에이전트 내용"),
                mapOf("projectId" to f.projectId, "taskId" to other, "revision" to 1, "content" to "에이전트 내용"),
            ),
        ).at("/results")

        assertThat(results[0]["ok"].asBoolean()).isFalse()
        assertThat(results[0]["reason"].asString()).isEqualTo("CONFLICT")
        assertThat(results[1]["ok"].asBoolean()).isTrue()
        val shown = screenTasks(f).associate { it["taskId"] to it["content"] }
        assertThat(shown[raced]).isEqualTo("멤버가 고친 내용")
        assertThat(shown[other]).isEqualTo("에이전트 내용")
    }

    @Test
    fun `다른 워크스페이스의 프로젝트와 할 일은 없는 것과 같고 워크스페이스 밖 담당은 규칙 위반이다`() {
        val f = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()
        val foreignTask = requireNotNull(fixtures.task(outsider.projectId, "남의 일").id)
        val connection = connect(f)

        val created = call(
            connection.token,
            "create_tasks",
            "items" to listOf(
                create(outsider.projectId, "남의 프로젝트에"),
                create(f.projectId, "밖의 사람에게", assignee = outsider.userId),
                create(f.projectId, "제대로 된 일"),
            ),
        ).at("/results")
        val updated = call(
            connection.token,
            "update_tasks",
            "items" to listOf(
                mapOf("projectId" to outsider.projectId, "taskId" to foreignTask, "revision" to 1, "content" to "덮기"),
            ),
        ).at("/results/0")

        assertThat(created.toList().map { it["reason"]?.asString() }).containsExactly("NOT_FOUND", "INVALID", null)
        assertThat(created.toList().map { it["index"].asInt() }).containsExactly(0, 1, 2)
        assertThat(updated["reason"].asString()).isEqualTo("NOT_FOUND")
        assertThat(screenTasks(outsider).single { it["taskId"] == foreignTask }["content"]).isEqualTo("남의 일")
    }

    @Test
    fun `담당과 기한은 none 으로 비우고 보내지 않은 필드는 그대로 둔다`() {
        val f = fixtures.memberWithNote()
        val connection = connect(f)
        val created = call(
            connection.token,
            "create_tasks",
            "items" to listOf(create(f.projectId, "회고 준비", assignee = "me", due = "2026-12-01")),
        ).at("/results/0")

        call(
            connection.token,
            "update_tasks",
            "items" to listOf(
                mapOf(
                    "projectId" to f.projectId,
                    "taskId" to created["taskId"].asString(),
                    "revision" to created["revision"].asLong(),
                    "assignee" to "none",
                    "due" to "none",
                ),
            ),
        )

        val shown = screenTasks(f).single { it["taskId"] == created["taskId"].asString() }
        assertThat(shown["assignee"]).isNull()
        assertThat(shown["due"]).isNull()
        assertThat(shown["content"]).isEqualTo("회고 준비")
        assertThat(shown["taskStatus"]).isEqualTo("OPEN")
    }

    @Test
    fun `같은 할 일을 두 번 고치거나 Long 을 넘는 판이나 없는 날짜를 보내면 호출 전체를 거절한다`() {
        val f = fixtures.memberWithNote()
        val connection = connect(f)
        val taskId = requireNotNull(fixtures.task(f.projectId, "한 번만").id)
        val twice = mapOf("projectId" to f.projectId, "taskId" to taskId, "revision" to 1, "content" to "바꿈")

        val duplicated = mcp.json(
            mcp.callTool(connection.token, "update_tasks", mapOf("items" to listOf(twice, twice))),
        )
        val impossible = mcp.json(
            mcp.callTool(
                connection.token,
                "create_tasks",
                mapOf("items" to listOf(create(f.projectId, "없는 날", due = "2026-02-30"))),
            ),
        )

        // 2^64 + 1 은 Long 으로 접으면 1 이 되어 판 검사를 비켜 간다
        val wrapped = mcp.json(
            mcp.callTool(
                connection.token,
                "update_tasks",
                mapOf("items" to listOf(twice + ("revision" to java.math.BigInteger("18446744073709551617")))),
            ),
        )

        assertThat(duplicated.at("/result/isError").asBoolean()).isTrue()
        assertThat(wrapped.at("/result/isError").asBoolean()).isTrue()
        assertThat(impossible.at("/result/isError").asBoolean()).isTrue()
        assertThat(fixtures.changeSources(taskId)).containsExactly("MEMBER")
        assertThat(screenTasks(f).map { it["content"] }).doesNotContain("없는 날")
    }

    private data class Connection(val token: String, val delegationId: String)

    private fun connect(f: MemberWithNote, allowTaskChanges: Boolean = true): Connection {
        val created = createAgentDelegationService(f.userId, f.workspaceId, "노트북", allowTaskChanges)
        return Connection(created.token, created.delegation.delegationId)
    }

    private fun create(projectId: String, content: String, assignee: String? = null, due: String? = null) =
        buildMap<String, Any> {
            put("projectId", projectId)
            put("content", content)
            assignee?.let { put("assignee", it) }
            due?.let { put("due", it) }
        }

    /** 화면이 부르는 할 일 목록. 도구가 쓴 것이 같은 저장소에서 바로 보이는지 본다. */
    private fun screenTasks(f: MemberWithNote): List<Map<String, Any?>> =
        given().cookie(cookieName(), accessToken(f.user))
            .get("/v1/workspaces/${f.workspaceId}/projects/${f.projectId}/tasks")
            .then().statusCode(200).extract().jsonPath().getList("data.tasks")

    /** 도구를 부르고 성공한 결과의 `structuredContent` 를 꺼낸다. */
    private fun call(token: String, tool: String, vararg arguments: Pair<String, Any>): JsonNode {
        val response = mcp.json(mcp.callTool(token, tool, mapOf(*arguments)))
        assertThat(response.at("/result/isError").asBoolean()).`as`(response.toString()).isFalse()
        return response.at("/result/structuredContent")
    }

    private companion object {
        val OPEN = KnowledgeTaskStatus.OPEN
    }
}
