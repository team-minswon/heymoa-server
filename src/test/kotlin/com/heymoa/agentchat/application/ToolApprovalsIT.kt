package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.application.dto.TurnRow
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.shared.application.Traffic
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.AgentChatStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.ToolApprovalStore
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.repository.findByIdOrNull
import java.time.Instant

class ToolApprovalsIT(
    private val toolApprovals: ToolApprovals,
    private val turnRows: TurnRows,
    private val parser: AgentChatEventParser,
    private val toolApprovalStore: ToolApprovalStore,
    private val fixtures: Fixtures,
    private val agentChatStore: AgentChatStore,
    private val startAgentChatTurnHandler: StartAgentChatTurnHandler,
) : AbstractIntegrationTest() {
    private lateinit var chatId: String
    private lateinit var turnId: String

    private fun event(name: String, json: String) = parser.parse(StreamFrame(ENTRY_ID, name, json))

    private fun register(
        userId: String,
        approvalId: String = "0K9GVJT2C4AP1",
        tool: String = "linear.create_issue",
        json: String = """{"approvalId":"$approvalId","toolCallId":"tc-1",""" +
            """"tool":"$tool","summary":"Linear 이슈 생성"}""",
        context: ToolContext = ToolContext.EMPTY,
    ): String? = toolApprovals.register(
        chatId,
        turnId,
        userId,
        event("tool_approval_request", json) as AgentChatEvent.ApprovalRequest,
        context,
    )

    private fun rowOf(name: String, json: String, context: ToolContext = ToolContext.EMPTY): TurnRow.Tool? =
        turnRows.of(chatId, listOf(event(name, json)), context) { "테스트" }.singleOrNull() as TurnRow.Tool?

    private fun resolved(json: String): TurnRow.Tool? {
        val rows = turnRows.of(chatId, listOf(event("tool_approval_resolved", json)), ToolContext.EMPTY) { "테스트" }
        toolApprovals.resolve(rows, Traffic.USER)
        return rows.singleOrNull() as TurnRow.Tool?
    }

    private fun toolRow(
        content: String,
        tool: String,
        decision: String? = null,
        status: String? = null,
        url: String? = null,
        refs: List<ScopeRef>? = null,
        resolves: TurnRow.Resolution? = null,
    ) = TurnRow.Tool(content, tool, decision, status, url, refs, Instant.ofEpochMilli(1), resolves)

    @Test
    fun `tool_approval_request는 PENDING row를 등록하고 행을 안 만든다`() {
        val userId = saveUserId()

        val registered = register(userId)

        assertThat(registered).isEqualTo("0K9GVJT2C4AP1")
        val row = requireNotNull(toolApprovalStore.findByIdOrNull("0K9GVJT2C4AP1"))
        assertThat(row.status).isEqualTo(ToolApprovalStatus.PENDING)
        assertThat(row.chatId).isEqualTo(chatId)
        assertThat(row.requestedByUserId).isEqualTo(userId)
        assertThat(row.tool).isEqualTo("linear.create_issue")
        assertThat(row.summary).isEqualTo("Linear 이슈 생성")
        assertThat(
            rowOf(
                "tool_approval_request",
                """{"approvalId":"0K9GVJT2C4AP1","tool":"linear.create_issue"}""",
            ),
        ).isNull()
    }

    @Test
    fun `같은 approvalId 재수신은 무시한다`() {
        val userId = saveUserId()
        register(userId, tool = "linear.create_issue")

        val reRegistered = register(userId, tool = "github.create_issue")

        assertThat(reRegistered).isNull()
        assertThat(toolApprovalStore.count()).isEqualTo(1)
        assertThat(requireNotNull(toolApprovalStore.findByIdOrNull("0K9GVJT2C4AP1")).tool)
            .isEqualTo("linear.create_issue")
    }

    @Test
    fun `같은 approvalId가 동시에 도착해도 예외 없이 한 건만 등록된다`() {
        val userId = saveUserId()
        val arrive = { register(userId) }

        val results = runConcurrently(arrive, arrive)

        assertThat(results).allMatch { it.isSuccess }
        assertThat(results.map { it.getOrNull() }).containsExactlyInAnyOrder("0K9GVJT2C4AP1", null)
        assertThat(toolApprovalStore.count()).isEqualTo(1)
    }

    @Test
    fun `resolved는 row를 확정하고 요약을 붙인 content로 행을 만든다`() {
        val userId = saveUserId()
        register(userId)

        val row = resolved("""{"approvalId":"0K9GVJT2C4AP1","decision":"APPROVED"}""")

        assertThat(requireNotNull(toolApprovalStore.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.APPROVED)
        assertThat(row).isEqualTo(
            toolRow(
                "테스트님이 승인 → Linear 이슈 생성",
                "linear.create_issue",
                decision = "APPROVED",
                resolves = TurnRow.Resolution("0K9GVJT2C4AP1", ToolApprovalStatus.APPROVED),
            ),
        )
    }

    @Test
    fun `row 없는 resolved는 행만 만들고 row를 만들지 않는다`() {
        saveUserId()

        val row = resolved("""{"approvalId":"0K9GVJT2C4AP0","decision":"REJECTED"}""")

        assertThat(toolApprovalStore.count()).isZero()
        assertThat(row).isEqualTo(toolRow("테스트님이 거절", "unknown", decision = "REJECTED"))
    }

    @Test
    fun `이미 확정된 승인의 resolved 재수신은 행을 두 벌로 안 만든다`() {
        val userId = saveUserId()
        register(userId)
        val json = """{"approvalId":"0K9GVJT2C4AP1","decision":"APPROVED"}"""
        assertThat(resolved(json)).isNotNull()

        assertThat(resolved(json)).isNull()

        assertThat(requireNotNull(toolApprovalStore.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.APPROVED)
    }

    @Test
    fun `result는 toolCallId 맵에서 tool을 찾아 summary·status·url로 행을 만들고 row를 안 바꾼다`() {
        val userId = saveUserId()
        register(userId)

        val row = rowOf(
            "tool_call_result",
            """{"toolCallId":"tc-1","status":"success","summary":"APP-12 생성됨","url":"https://linear.app/i/APP-12"}""",
            ToolContext.EMPTY.copy(tool = mapOf("tc-1" to "linear.create_issue")),
        )

        assertThat(row).isEqualTo(
            toolRow(
                "APP-12 생성됨",
                "linear.create_issue",
                status = "success",
                url = "https://linear.app/i/APP-12",
            ),
        )
        assertThat(requireNotNull(toolApprovalStore.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `카드가 TTL 로 걷혀도 승인 row 에서 도구 이름을 찾는다`() {
        val userId = saveUserId()
        register(userId)
        val segment = listOf(
            event("tool_approval_resolved", """{"approvalId":"0K9GVJT2C4AP1","decision":"APPROVED"}"""),
            event("tool_call_result", """{"toolCallId":"tc-1","status":"success"}"""),
        )

        val context = turnRows.contextOf(chatId, segment, segment)

        assertThat(context.fallbackTool).isEqualTo("linear.create_issue")
    }

    @Test
    fun `승인 row 도 없으면 unknown 으로 남는다`() {
        saveUserId()
        val segment = listOf(
            event("tool_approval_resolved", """{"approvalId":"0K9GVJT2C4AP0","decision":"APPROVED"}"""),
            event("tool_call_result", """{"toolCallId":"tc-1","status":"success"}"""),
        )

        val context = turnRows.contextOf(chatId, segment, segment)

        assertThat(rowOf("tool_call_result", """{"toolCallId":"tc-1","status":"success"}""", context)?.tool)
            .isEqualTo("unknown")
    }

    @Test
    fun `등록한 승인은 스트림이 끝나도 PENDING 으로 남는다`() {
        val userId = saveUserId()
        register(userId)

        assertThat(requireNotNull(toolApprovalStore.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `파싱 실패·필수 필드 누락은 warn 후 no-op이다`() {
        val userId = saveUserId()

        register(userId, json = "json 아님")
        register(userId, json = """{"approvalId":"0K9GVJT2C4AP1"}""")
        val withoutDecision = resolved("""{"approvalId":"0K9GVJT2C4AP1"}""")
        val withoutStatus = rowOf("tool_call_result", """{"toolCallId":"tc-1"}""")

        assertThat(toolApprovalStore.count()).isZero()
        assertThat(withoutDecision).isNull()
        assertThat(withoutStatus).isNull()
    }

    @Test
    fun `사라진 채팅의 승인 요청은 등록하지 않는다`() {
        val userId = saveUserId()
        agentChatStore.deleteById(chatId)
        agentChatStore.flush()

        val registered = register(userId)

        assertThat(registered).isNull()
        assertThat(toolApprovalStore.count()).isZero()
    }

    @Test
    fun `대화를 지우면 승인도 같이 지워진다`() {
        val userId = saveUserId()
        register(userId)
        assertThat(toolApprovalStore.count()).isOne()

        agentChatStore.deleteById(chatId)
        agentChatStore.flush()

        assertThat(toolApprovalStore.count()).isZero()
    }

    @Test
    fun `없는 대화를 가리키는 승인은 DB 가 거절한다`() {
        val userId = saveUserId()

        assertThatThrownBy {
            toolApprovalStore.saveAndFlush(
                ToolApproval.create("0K9GVJT2C4AP2", "0K9GVJT2C4AP9", null, userId, "linear.create_issue", null, null),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun saveUserId(): String {
        val t = fixtures.liveTurn()
        chatId = t.chatId
        turnId = t.turnId
        return t.userId
    }

    companion object {
        private const val ENTRY_ID = "1-0"
    }
}
