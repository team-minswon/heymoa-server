package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.application.dto.TurnRow
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.repository.findByIdOrNull
import java.time.Instant

class ToolApprovalEventHandlerIT(
    private val handler: ToolApprovalEventHandler,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val fixtures: Fixtures,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val startAgentChatTurnHandler: StartAgentChatTurnHandler,
) : AbstractIntegrationTest() {
    /** 승인 등록은 실재하는 채팅을 요구한다 — V30이 `chat_id`에 FK를 걸었다. */
    private lateinit var chatId: String

    /** **그리고 실재하는 턴도 요구한다** — V33 이 `turn_id` 에 FK 를 걸었다. */
    private lateinit var turnId: String

    private fun frame(event: String, json: String) = StreamFrame(ENTRY_ID, event, json)

    private fun register(
        userId: String,
        approvalId: String = "0K9GVJT2C4AP1",
        tool: String = "linear.create_issue",
        json: String = """{"approvalId":"$approvalId","toolCallId":"tc-1",""" +
            """"tool":"$tool","summary":"Linear 이슈 생성"}""",
        context: ToolContext = ToolContext.EMPTY,
    ): String? = handler.register(
        chatId,
        turnId,
        userId,
        frame(ToolApprovalEventHandler.EVENT_APPROVAL_REQUEST, json),
        context,
    )

    private fun rowOf(event: String, json: String, context: ToolContext = ToolContext.EMPTY): TurnRow.Tool? =
        handler.rowOf(chatId, { "테스트" }, frame(event, json), context)

    /**
     * 정산이 하는 순서다 — **행을 먼저 만들고 확정한다.** 뒤집으면 [ToolApprovalEventHandler.rowOf]
     * 가 이미 확정된 것으로 보고 행을 건너뛴다.
     */
    private fun resolved(json: String): TurnRow.Tool? {
        val row = rowOf(ToolApprovalEventHandler.EVENT_APPROVAL_RESOLVED, json)
        handler.resolve(chatId, frame(ToolApprovalEventHandler.EVENT_APPROVAL_RESOLVED, json))
        return row
    }

    private fun toolRow(
        content: String,
        tool: String,
        decision: String? = null,
        status: String? = null,
        url: String? = null,
        refs: List<ScopeRef>? = null,
    ) = TurnRow.Tool(content, tool, decision, status, url, refs, Instant.ofEpochMilli(1))

    @Test
    fun `tool_approval_request는 PENDING row를 등록하고 행을 안 만든다`() {
        val userId = saveUserId()

        val registered = register(userId)

        // 등록한 approvalId를 호출자(정산)에게 알려야 카드를 세웠는지 판정할 수 있다.
        assertThat(registered).isEqualTo("0K9GVJT2C4AP1")
        val row = requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1"))
        assertThat(row.status).isEqualTo(ToolApprovalStatus.PENDING)
        assertThat(row.chatId).isEqualTo(chatId)
        assertThat(row.requestedByUserId).isEqualTo(userId)
        assertThat(row.tool).isEqualTo("linear.create_issue")
        assertThat(row.summary).isEqualTo("Linear 이슈 생성")
        assertThat(
            rowOf(
                ToolApprovalEventHandler.EVENT_APPROVAL_REQUEST,
                """{"approvalId":"0K9GVJT2C4AP1","tool":"linear.create_issue"}""",
            ),
        ).isNull()
    }

    @Test
    fun `같은 approvalId 재수신은 무시한다`() {
        val userId = saveUserId()
        register(userId, tool = "linear.create_issue")

        val reRegistered = register(userId, tool = "github.create_issue")

        // 재수신은 등록이 아니므로 null — 남의(또는 이미 등록된) 승인을 내 것으로 가져가지 않는다.
        assertThat(reRegistered).isNull()
        assertThat(toolApprovalJpaRepository.count()).isEqualTo(1)
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).tool)
            .isEqualTo("linear.create_issue")
    }

    @Test
    fun `같은 approvalId가 동시에 도착해도 예외 없이 한 건만 등록된다`() {
        // "조회로 확인하고 없으면 저장"이면 둘 다 검사를 통과해 PK가 충돌하고, JPA의 INSERT는 커밋
        // 시점에 나가므로 그 예외가 정산까지 올라가 승인 대기 중인 스트림을 끊는다.
        val userId = saveUserId()
        val arrive = { register(userId) }

        val results = runConcurrently(arrive, arrive)

        assertThat(results).allMatch { it.isSuccess }
        // 등록에 성공한 쪽만 approvalId를 받는다 — 진 쪽이 남의 승인을 자기 것으로 가져가면 안 된다.
        assertThat(results.map { it.getOrNull() }).containsExactlyInAnyOrder("0K9GVJT2C4AP1", null)
        assertThat(toolApprovalJpaRepository.count()).isEqualTo(1)
    }

    @Test
    fun `resolved는 row를 확정하고 요약을 붙인 content로 행을 만든다`() {
        val userId = saveUserId()
        register(userId)

        val row = resolved("""{"approvalId":"0K9GVJT2C4AP1","decision":"APPROVED"}""")

        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.APPROVED)
        assertThat(row).isEqualTo(
            toolRow("테스트님이 승인 → Linear 이슈 생성", "linear.create_issue", decision = "APPROVED"),
        )
    }

    @Test
    fun `row 없는 resolved는 행만 만들고 row를 만들지 않는다`() {
        saveUserId()

        val row = resolved("""{"approvalId":"0K9GVJT2C4AP0","decision":"REJECTED"}""")

        assertThat(toolApprovalJpaRepository.count()).isZero()
        assertThat(row).isEqualTo(toolRow("테스트님이 거절", "unknown", decision = "REJECTED"))
    }

    @Test
    fun `이미 확정된 승인의 resolved 재수신은 행을 두 벌로 안 만든다`() {
        val userId = saveUserId()
        register(userId)
        val json = """{"approvalId":"0K9GVJT2C4AP1","decision":"APPROVED"}"""
        assertThat(resolved(json)).isNotNull()

        assertThat(resolved(json)).isNull()

        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.APPROVED)
    }

    @Test
    fun `result는 toolCallId 맵에서 tool을 찾아 summary·status·url로 행을 만들고 row를 안 바꾼다`() {
        val userId = saveUserId()
        register(userId)

        val row = rowOf(
            ToolApprovalEventHandler.EVENT_CALL_RESULT,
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
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.PENDING)
    }

    /**
     * ★ **승인 대기에는 상한이 없는데 스트림 TTL 은 600초다.**
     *
     * 10분 넘게 기다린 승인은 앞 구간이 통째로 걷힌 뒤에 재개된다 — 카드 프레임도
     * `tool_call_start` 도 없다. 승인 row 를 안 보면 그 도구 행이 `unknown` 으로 **영구히 굳는다.**
     */
    @Test
    fun `카드가 TTL 로 걷혀도 승인 row 에서 도구 이름을 찾는다`() {
        val userId = saveUserId()
        register(userId)
        val resolved = frame(
            ToolApprovalEventHandler.EVENT_APPROVAL_RESOLVED,
            """{"approvalId":"0K9GVJT2C4AP1","decision":"APPROVED"}""",
        )
        val result = frame(ToolApprovalEventHandler.EVENT_CALL_RESULT, """{"toolCallId":"tc-1","status":"success"}""")
        // 카드도 tool_call_start 도 없다. 남은 것은 재개 뒤 프레임뿐이다.
        val segment = listOf(resolved, result)

        val context = handler.contextOf(chatId, segment, segment)

        assertThat(handler.rowOf(chatId, { "테스트" }, result, context)?.tool).isEqualTo("linear.create_issue")
    }

    @Test
    fun `승인 row 도 없으면 unknown 으로 남는다`() {
        saveUserId()
        val resolved = frame(
            ToolApprovalEventHandler.EVENT_APPROVAL_RESOLVED,
            """{"approvalId":"0K9GVJT2C4AP0","decision":"APPROVED"}""",
        )
        val result = frame(ToolApprovalEventHandler.EVENT_CALL_RESULT, """{"toolCallId":"tc-1","status":"success"}""")
        val segment = listOf(resolved, result)

        val context = handler.contextOf(chatId, segment, segment)

        assertThat(handler.rowOf(chatId, { "테스트" }, result, context)?.tool).isEqualTo("unknown")
    }

    /**
     * ★ **스트림이 끝났다고 승인을 만료시키지 않는다.** 1차 스트림이 승인 카드로 **정상 종료**
     * 하므로, 예전처럼 끝날 때 잔존 PENDING 을 걷으면 **방금 만든 카드를 스스로 죽인다.**
     * 승인은 사람이 답할 때까지 살고 탈출구는 「중지」 하나다 (APP-487).
     */
    @Test
    fun `등록한 승인은 스트림이 끝나도 PENDING 으로 남는다`() {
        val userId = saveUserId()
        register(userId)

        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `파싱 실패·필수 필드 누락은 warn 후 no-op이다`() {
        val userId = saveUserId()

        register(userId, json = "json 아님")
        register(userId, json = """{"approvalId":"0K9GVJT2C4AP1"}""")
        val withoutDecision = resolved("""{"approvalId":"0K9GVJT2C4AP1"}""")
        val withoutStatus = rowOf(ToolApprovalEventHandler.EVENT_CALL_RESULT, """{"toolCallId":"tc-1"}""")

        assertThat(toolApprovalJpaRepository.count()).isZero()
        assertThat(withoutDecision).isNull()
        assertThat(withoutStatus).isNull()
    }

    @Test
    fun `사라진 채팅의 승인 요청은 등록하지 않는다`() {
        val userId = saveUserId()
        // 대화가 지워진 뒤 도착한 요청을 넣으면, 아무도 안 가리키는 고아 행이 요청자 ID와
        // summary 를 담은 채 남는다. **이제 chat_id 에 진짜 FK 가 걸려 있어** 넣으려 해도
        // DB 가 막지만, 그 앞에서 거르는 것이 이 검사의 주제다.
        agentChatJpaRepository.deleteById(chatId)
        agentChatJpaRepository.flush()

        val registered = register(userId)

        assertThat(registered).isNull()
        assertThat(toolApprovalJpaRepository.count()).isZero()
    }

    /**
     * V18은 `note_id` 컬럼에 FK를 따로 달아 **노트 삭제 cascade를 흉내 냈다** — `chat_id`가
     * `agent_chats`와 `note_shared_chats` 둘 중 하나를 가리키는 다형 참조라 FK를 못 걸었기 때문이다.
     * 공유챗이 사라지면서 그 흉내가 진짜 FK 하나로 대체됐고, 이 검사가 그 대체를 붙든다.
     */
    @Test
    fun `대화를 지우면 승인도 같이 지워진다`() {
        val userId = saveUserId()
        register(userId)
        assertThat(toolApprovalJpaRepository.count()).isOne()

        agentChatJpaRepository.deleteById(chatId)
        agentChatJpaRepository.flush()

        assertThat(toolApprovalJpaRepository.count()).isZero()
    }

    /**
     * 등록 경로(`insertIfAbsent`)는 `SELECT ... FROM agent_chats`로 먼저 거르지만, 그 앞을 지나
     * 들어오는 값이 있으면 **DB가 마지막으로 막는다.** 고아 행이 남을 자리가 없다는 뜻이다.
     */
    @Test
    fun `없는 대화를 가리키는 승인은 DB 가 거절한다`() {
        val userId = saveUserId()

        assertThatThrownBy {
            toolApprovalJpaRepository.saveAndFlush(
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
        /** 프레임 시각이 곧 행의 시각이다. `1-0` 은 epoch + 1ms. */
        private const val ENTRY_ID = "1-0"
    }
}
