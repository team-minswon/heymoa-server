package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentApprovalExecutionRepository
import com.heymoa.agentchat.application.AgentChatMessageRepository
import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.AgentApprovalExecution
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.LiveTurn
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.workspace.application.WorkspaceMemberRepository
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AgentApiAspectApiTest(
    private val fixtures: Fixtures,
    private val approvals: ToolApprovalRepository,
    private val turns: AgentChatTurnRepository,
    private val members: WorkspaceMemberRepository,
    private val controller: AgentApiFixtureController,
    private val executions: AgentApprovalExecutionRepository,
    private val messages: AgentChatMessageRepository,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractApiTest() {
    @BeforeEach
    fun resetCalls() {
        controller.calls.set(0)
    }

    @Test
    fun `승인된 쓰기는 서비스를 부르고 같은 승인으로 다시 오면 첫 응답을 그대로 돌려준다`() {
        val t = fixtures.liveTurn()
        val approvalId = approval(t)

        repeat(2) {
            write(approvalId, t.userId).statusCode(201).body("data", equalTo(1))
        }

        assertThat(controller.calls.get()).isEqualTo(1)
    }

    @Test
    fun `같은 승인으로 동시에 오면 뒤의 요청은 앞이 끝나길 기다렸다가 첫 응답을 받는다`() {
        val t = fixtures.liveTurn()
        val approvalId = approval(t)

        val gate = AgentApiFixtureController.Gate().also { controller.slowWriteGate = it }
        val pool = Executors.newFixedThreadPool(2)
        val results = try {
            // 첫 요청이 키를 잡은 채 서비스 안에 머무는 동안 둘째 요청이 같은 키에서 기다리는 것을 확인한 뒤에 풀어 줍니다
            val first = pool.submit<Int> { write(approvalId, t.userId, "slow-writes").extract().statusCode() }
            assertThat(gate.entered.await(TIMEOUT.seconds, TimeUnit.SECONDS)).isTrue()
            val second = pool.submit<Int> { write(approvalId, t.userId, "slow-writes").extract().statusCode() }
            await().atMost(TIMEOUT).until { (lockWaiters() ?: 0) > 0 }
            gate.release.countDown()
            listOf(first, second).map { it.get(TIMEOUT.seconds, TimeUnit.SECONDS) }
        } finally {
            gate.release.countDown()
            controller.slowWriteGate = null
            pool.shutdownNow()
        }

        assertThat(results).containsExactly(201, 201)
        assertThat(controller.calls.get()).isEqualTo(1)
    }

    @Test
    fun `확정된 APPROVED 승인도 쓰기를 허락한다`() {
        val t = fixtures.liveTurn()
        val approvalId = approval(t)
        val approval = requireNotNull(approvals.findById(approvalId))
        approvals.save(approval.apply { resolve(ToolApprovalStatus.APPROVED, Instant.now()) })

        write(approvalId, t.userId).statusCode(201)

        assertThat(controller.calls.get()).isEqualTo(1)
    }

    @Test
    fun `업무 오류도 첫 응답으로 남아 다시 오면 서비스를 부르지 않고 같은 오류를 돌려준다`() {
        val t = fixtures.liveTurn()
        val approvalId = approval(t)

        repeat(2) {
            write(approvalId, t.userId, "failing-writes").statusCode(404).body("error.code", equalTo("NOTE_NOT_FOUND"))
        }

        assertThat(controller.calls.get()).isEqualTo(1)
    }

    @Test
    fun `5xx 응답은 실행 기록에 남지 않아 같은 승인으로 다시 오면 다시 돈다`() {
        val t = fixtures.liveTurn()
        val approvalId = approval(t)

        write(approvalId, t.userId, "flaky-writes").statusCode(503)
        assertThat(executions.find(approvalId, AgentApprovalExecution.SINGLE_ITEM_KEY)).isNull()
        write(approvalId, t.userId, "flaky-writes").statusCode(201).body("data", equalTo(2))

        assertThat(controller.calls.get()).isEqualTo(2)
    }

    @Test
    fun `승인이 없으면 거절한다`() {
        val t = fixtures.liveTurn()

        write(TestTsid.of("no-approval"), t.userId).statusCode(403).body("error.code", equalTo(INVALID))

        assertThat(controller.calls.get()).isZero()
    }

    @Test
    fun `거절된 승인은 거절한다`() {
        val t = fixtures.liveTurn()
        val approvalId = approval(t, decision = ToolApprovalDecision.REJECTED)

        write(approvalId, t.userId).statusCode(403).body("error.code", equalTo(INVALID))

        assertThat(controller.calls.get()).isZero()
    }

    @Test
    fun `다른 사람의 승인은 거절한다`() {
        val t = fixtures.liveTurn()
        val approvalId = approval(t)
        val other = fixtures.addMember(t.f.workspace)

        write(approvalId, requireNotNull(other.id)).statusCode(403).body("error.code", equalTo(INVALID))

        assertThat(controller.calls.get()).isZero()
    }

    @Test
    fun `끝난 턴의 승인은 거절한다`() {
        val t = fixtures.liveTurn()
        val approvalId = approval(t)
        turns.settle(t.turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        write(approvalId, t.userId).statusCode(403).body("error.code", equalTo(INVALID))

        assertThat(controller.calls.get()).isZero()
    }

    @Test
    fun `경로와 짝이 아닌 도구의 승인은 거절한다`() {
        val t = fixtures.liveTurn()
        val approvalId = approval(t, tool = AgentWriteOperation.TASK_UPDATE.toolName)

        write(approvalId, t.userId).statusCode(403).body("error.code", equalTo(INVALID))

        assertThat(controller.calls.get()).isZero()
    }

    @Test
    fun `워크스페이스에서 빠진 사람의 승인은 공개 경로와 같은 오류로 거절한다`() {
        val t = fixtures.liveTurn()
        val approvalId = approval(t)
        members.delete(requireNotNull(members.findByWorkspaceIdAndUserId(t.workspaceId, t.userId)))

        write(approvalId, t.userId).statusCode(404).body("error.code", equalTo("WORKSPACE_NOT_FOUND"))

        assertThat(controller.calls.get()).isZero()
    }

    @Test
    fun `살아 있는 턴의 주인은 읽는다`() {
        val t = fixtures.liveTurn()

        read(t.turnId, t.userId).statusCode(200)

        assertThat(controller.calls.get()).isEqualTo(1)
    }

    @Test
    fun `읽기 인증 파라미터가 중복되면 값이 같아도 서비스를 부르지 않는다`() {
        val t = fixtures.liveTurn()
        listOf("turnId" to t.turnId, "requestedBy" to t.userId).forEach { (parameter, value) ->
            listOf(value, TestTsid.of("other-$parameter")).forEach { duplicate ->
                given().header(TOKEN_HEADER, TOKEN)
                    .queryParam("turnId", t.turnId).queryParam("requestedBy", t.userId)
                    .queryParam(parameter, duplicate)
                    .get("/internal/v1/test/agent-api/reads").then()
                    .statusCode(404).body("error.code", equalTo("AGENT_CHAT_TURN_NOT_FOUND"))
            }
        }
        assertThat(controller.calls.get()).isZero()
    }

    @Test
    fun `끝난 턴으로는 읽지 못한다`() {
        val t = fixtures.liveTurn()
        turns.settle(t.turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        read(t.turnId, t.userId).statusCode(404).body("error.code", equalTo("AGENT_CHAT_TURN_NOT_FOUND"))

        assertThat(controller.calls.get()).isZero()
    }

    @Test
    fun `남의 턴으로는 읽지 못한다`() {
        val t = fixtures.liveTurn()
        val other = fixtures.addMember(t.f.workspace)

        read(
            t.turnId,
            requireNotNull(other.id),
        ).statusCode(404).body("error.code", equalTo("AGENT_CHAT_TURN_NOT_FOUND"))

        assertThat(controller.calls.get()).isZero()
    }

    @Test
    fun `같은 승인으로 다른 요청을 보내면 첫 응답을 돌려주지 않고 거절하며 서비스를 부르지 않는다`() {
        val t = fixtures.liveTurn()
        val approvalId = approval(t)
        write(approvalId, t.userId).statusCode(201)

        write(approvalId, t.userId, "slow-writes")
            .statusCode(403)
            .body("error.code", equalTo("AGENT_APPROVAL_INVALID"))

        assertThat(controller.calls.get()).isEqualTo(1)
    }

    @Test
    fun `항목별 쓰기가 항목 실행 기록을 거치지 않으면 실패하고 쓴 것도 남지 않는다`() {
        val t = fixtures.liveTurn()
        val approvalId = approval(t)

        write(approvalId, t.userId, "unrecorded-batch-writes").statusCode(500)

        assertThat(executions.find(approvalId, AgentApiFixtureController.UNRECORDED_KEY)).isNull()
    }

    @Test
    fun `쓰기 결과를 작업과 결과별로 센다`() {
        val t = fixtures.liveTurn()
        MeterCapture().use { meters ->
            write(fixtures.toolApproval(t, AgentWriteOperation.NOTE_CREATE), t.userId).statusCode(201)
            write(fixtures.toolApproval(t, AgentWriteOperation.NOTE_CREATE), t.userId, "failing-writes").statusCode(404)
            write(
                fixtures.toolApproval(t, AgentWriteOperation.NOTE_CREATE),
                t.userId,
                "unrecorded-batch-writes",
            ).statusCode(500)
            write("0HZX2K7M9Q4AT", t.userId).statusCode(403)

            fun count(outcome: String) =
                meters.counter("agentapi.write.finished", "operation", "NOTE_CREATE", "outcome", outcome)
            assertThat(count("success")).isEqualTo(1.0)
            assertThat(count("NOTE_NOT_FOUND")).isEqualTo(1.0)
            assertThat(count("error")).isEqualTo(1.0)
            assertThat(count("AGENT_APPROVAL_INVALID")).isEqualTo(1.0)
        }
    }

    @Test
    fun `노트 카드 턴에서 같은 프로젝트의 다른 노트는 범위 밖으로 거절하고 서비스를 부르지 않는다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val other = requireNotNull(fixtures.note(t.f.project, "다른 회의").id)

        noteRead(t, other).statusCode(403).body("error.code", equalTo(SCOPE_DENIED))
        noteWrite(fixtures.toolApproval(t, AgentWriteOperation.NOTE_UPDATE), t, other)
            .statusCode(403)
            .body("error.code", equalTo(SCOPE_DENIED))

        assertThat(controller.calls.get()).isZero()
        noteRead(t, t.f.noteId).statusCode(200)
    }

    @Test
    fun `범위 밖 거절은 승인을 요청에 묶지 않아 같은 승인으로 범위 안 쓰기가 통과한다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val other = requireNotNull(fixtures.note(t.f.project, "다른 회의").id)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.NOTE_UPDATE)

        noteWrite(approvalId, t, other).statusCode(403).body("error.code", equalTo(SCOPE_DENIED))
        assertThat(approvals.findById(approvalId)?.requestHash).isNull()
        noteWrite(approvalId, t, t.f.noteId).statusCode(200)

        assertThat(controller.calls.get()).isEqualTo(1)
    }

    @Test
    fun `쓰기의 범위는 승인한 턴의 카드로 보고 대화의 다른 질문에 붙인 카드는 보지 않는다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val other = requireNotNull(fixtures.note(t.f.project, "다른 회의").id)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.NOTE_UPDATE)
        // 승인한 턴 뒤에 다른 카드를 붙인 질문 행. 살아 있는 턴이 하나뿐이라 실제 다음 턴은 승인 턴이 끝나야 생깁니다
        messages.save(AgentChatMessage.createUser(t.chatId, null, "다음 질문", listOf(ScopeRef(ScopeRefKind.NOTE, other))))

        noteWrite(approvalId, t, other).statusCode(403).body("error.code", equalTo(SCOPE_DENIED))
        noteWrite(approvalId, t, t.f.noteId).statusCode(200)
    }

    @Test
    fun `프로젝트 카드 턴은 그 프로젝트의 노트를 쓰고 카드가 없는 턴은 워크스페이스의 노트를 쓴다`() {
        val carded = fixtures.liveTurn(card = ScopeRefKind.PROJECT)
        val sibling = requireNotNull(fixtures.note(carded.f.project, "같은 프로젝트 회의").id)
        val plain = fixtures.liveTurn()
        val elsewhere = requireNotNull(fixtures.note(fixtures.project(plain.f.workspace, "다른 프로젝트")).id)

        noteWrite(fixtures.toolApproval(carded, AgentWriteOperation.NOTE_UPDATE), carded, sibling).statusCode(200)
        noteWrite(fixtures.toolApproval(plain, AgentWriteOperation.NOTE_UPDATE), plain, elsewhere).statusCode(200)

        assertThat(controller.calls.get()).isEqualTo(2)
    }

    private fun noteWrite(approvalId: String, t: LiveTurn, noteId: String): ValidatableResponse =
        given().header(TOKEN_HEADER, TOKEN)
            .queryParam("approvalId", approvalId)
            .queryParam("requestedBy", t.userId)
            .post("/internal/v1/test/agent-api/notes/{noteId}/writes", noteId)
            .then()

    private fun noteRead(t: LiveTurn, noteId: String): ValidatableResponse = given().header(TOKEN_HEADER, TOKEN)
        .queryParam("turnId", t.turnId)
        .queryParam("requestedBy", t.userId)
        .get("/internal/v1/test/agent-api/notes/{noteId}/reads", noteId)
        .then()

    /** 행 잠금을 기다리는 이 DB 의 연결 수입니다. */
    private fun lockWaiters() = jdbcTemplate.queryForObject(
        "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'",
        Int::class.java,
    )

    private fun approval(
        t: LiveTurn,
        tool: String = AgentWriteOperation.NOTE_CREATE.toolName,
        decision: ToolApprovalDecision = ToolApprovalDecision.APPROVED,
    ): String {
        val id = TestTsid.of("approval-${t.turnId}")
        approvals.insertIfAbsent(ToolApproval.create(id, t.chatId, t.turnId, t.userId, tool, null, null))
        approvals.claimForResolution(id, decision)
        return id
    }

    private fun write(approvalId: String, requestedBy: String, path: String = "writes"): ValidatableResponse =
        given().header(TOKEN_HEADER, TOKEN)
            .queryParam("approvalId", approvalId)
            .queryParam("requestedBy", requestedBy)
            .post("/internal/v1/test/agent-api/$path")
            .then()

    private fun read(turnId: String, requestedBy: String): ValidatableResponse = given().header(TOKEN_HEADER, TOKEN)
        .queryParam("turnId", turnId)
        .queryParam("requestedBy", requestedBy)
        .get("/internal/v1/test/agent-api/reads")
        .then()

    private companion object {
        const val TOKEN_HEADER = "X-Internal-Token"
        const val TOKEN = "test-internal-token"
        const val INVALID = "AGENT_APPROVAL_INVALID"
        const val SCOPE_DENIED = "AGENT_SCOPE_DENIED"
        val TIMEOUT: Duration = Duration.ofSeconds(10)
    }
}
