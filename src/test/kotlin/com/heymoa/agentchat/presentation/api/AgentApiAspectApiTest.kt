package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentApprovalExecutionRepository
import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.AgentApprovalExecution
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.LiveTurn
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.workspace.application.WorkspaceMemberRepository
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Instant

class AgentApiAspectApiTest(
    private val fixtures: Fixtures,
    private val approvals: ToolApprovalRepository,
    private val approvalJpa: ToolApprovalJpaRepository,
    private val turns: AgentChatTurnRepository,
    private val members: WorkspaceMemberRepository,
    private val controller: AgentApiFixtureController,
    private val executions: AgentApprovalExecutionRepository,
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

        val results = runConcurrently(
            { write(approvalId, t.userId, "slow-writes").extract().statusCode() },
            { write(approvalId, t.userId, "slow-writes").extract().statusCode() },
        )

        assertThat(results.map { it.getOrThrow() }).containsExactly(201, 201)
        assertThat(controller.calls.get()).isEqualTo(1)
    }

    @Test
    fun `확정된 APPROVED 승인도 쓰기를 허락한다`() {
        val t = fixtures.liveTurn()
        val approvalId = approval(t)
        val approval = approvalJpa.findById(approvalId).orElseThrow()
        approvalJpa.saveAndFlush(approval.apply { resolve(ToolApprovalStatus.APPROVED, Instant.now()) })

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
        val approvalId = approval(t, decision = "REJECTED")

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

    private fun approval(
        t: LiveTurn,
        tool: String = AgentWriteOperation.NOTE_CREATE.toolName,
        decision: String = "APPROVED",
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
    }
}
