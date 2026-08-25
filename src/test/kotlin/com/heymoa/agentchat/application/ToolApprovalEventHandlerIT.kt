package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.repository.findByIdOrNull
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class ToolApprovalEventHandlerIT(
    private val handler: ToolApprovalEventHandler,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val toolApprovalRepository: ToolApprovalRepository,
    private val fixtures: Fixtures,
    private val agentChatJpaRepository: AgentChatJpaRepository,
) : AbstractIntegrationTest() {
    /** 승인 등록은 실재하는 채팅을 요구한다 — V30이 `chat_id`에 FK를 걸었다. */
    private lateinit var chatId: String

    /** appendTool 호출 기록 — (content, toolName, decision, status, url). */
    private class Recorder {
        val calls = mutableListOf<List<String?>>()
        val callback: (String, String, String?, String?, String?) -> Unit =
            { content, toolName, decision, status, url -> calls += listOf(content, toolName, decision, status, url) }
    }

    @Test
    fun `tool_approval_request는 PENDING row를 등록하고 tee하지 않는다`() {
        val userId = saveUserId()
        val recorder = Recorder()

        val registered = handler.handle(
            chatId,
            userId,
            "테스트",
            "tool_approval_request",
            """{"approvalId":"0K9GVJT2C4AP1","toolCallId":"tc-1",""" +
                """"tool":"linear.create_issue","summary":"Linear 이슈 생성"}""",
            emptyMap(),
            recorder.callback,
        )

        // 등록한 approvalId를 호출자(relay)에게 알려야 스트림 스코프로 모아 자기 것만 만료시킬 수 있다.
        assertThat(registered).isEqualTo("0K9GVJT2C4AP1")
        val row = requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1"))
        assertThat(row.status).isEqualTo(ToolApprovalStatus.PENDING)
        assertThat(row.chatId).isEqualTo(chatId)
        assertThat(row.requestedByUserId).isEqualTo(userId)
        assertThat(row.tool).isEqualTo("linear.create_issue")
        assertThat(row.summary).isEqualTo("Linear 이슈 생성")
        assertThat(recorder.calls).isEmpty()
    }

    @Test
    fun `같은 approvalId 재수신은 무시한다`() {
        val userId = saveUserId()
        val recorder = Recorder()
        request(userId, recorder, tool = "linear.create_issue")

        val reRegistered = request(userId, recorder, tool = "github.create_issue")

        // 재수신은 등록이 아니므로 null — 남의(또는 이미 등록된) 승인을 내 만료 대상으로 가져가지 않는다.
        assertThat(reRegistered).isNull()
        assertThat(toolApprovalJpaRepository.count()).isEqualTo(1)
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).tool)
            .isEqualTo("linear.create_issue")
    }

    @Test
    fun `같은 approvalId가 동시에 도착해도 예외 없이 한 건만 등록된다`() {
        // "조회로 확인하고 없으면 저장"이면 둘 다 검사를 통과해 PK가 충돌하고, JPA의 INSERT는 커밋
        // 시점에 나가므로 그 예외가 relay까지 올라가 승인 대기 중인 스트림을 끊는다.
        val userId = saveUserId()
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures = (1..2).map {
                executor.submit(
                    Callable {
                        start.await()
                        runCatching { request(userId, Recorder()) }
                    },
                )
            }
            start.countDown()
            val results = futures.map { it.get() }

            assertThat(results).allMatch { it.isSuccess }
            // 등록에 성공한 쪽만 approvalId를 받는다 — 진 쪽이 남의 승인을 만료 대상으로 가져가면 안 된다.
            assertThat(results.map { it.getOrNull() }).containsExactlyInAnyOrder("0K9GVJT2C4AP1", null)
            assertThat(toolApprovalJpaRepository.count()).isEqualTo(1)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `13자 TSID가 아닌 approvalId는 등록하지 않고 스트림을 죽이지 않는다`() {
        // 계약상 heymoa-ai가 13자 TSID로 발급한다. 어기면 등록만 건너뛰고 passthrough는 계속돼야 한다.
        val userId = saveUserId()
        val recorder = Recorder()

        val registered = request(userId, recorder, approvalId = "ap-9f1c2b")

        assertThat(registered).isNull()
        assertThat(toolApprovalJpaRepository.count()).isZero()
        assertThat(recorder.calls).isEmpty()
    }

    @Test
    fun `resolved는 row를 확정하고 요약을 붙인 content로 tee한다`() {
        val userId = saveUserId()
        val recorder = Recorder()
        request(userId, recorder)

        handler.handle(
            chatId,
            userId,
            "테스트",
            "tool_approval_resolved",
            """{"approvalId":"0K9GVJT2C4AP1","decision":"APPROVED"}""",
            emptyMap(),
            recorder.callback,
        )

        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.APPROVED)
        assertThat(recorder.calls).containsExactly(
            listOf("테스트님이 승인 → Linear 이슈 생성", "linear.create_issue", "APPROVED", null, null),
        )
    }

    @Test
    fun `row 없는 resolved는 tee만 하고 row를 만들지 않는다`() {
        val userId = saveUserId()
        val recorder = Recorder()

        handler.handle(
            chatId,
            userId,
            "테스트",
            "tool_approval_resolved",
            """{"approvalId":"0K9GVJT2C4AP0","decision":"REJECTED"}""",
            emptyMap(),
            recorder.callback,
        )

        assertThat(toolApprovalJpaRepository.count()).isZero()
        assertThat(recorder.calls).containsExactly(listOf("테스트님이 거절", "unknown", "REJECTED", null, null))
    }

    @Test
    fun `이미 확정된 승인의 resolved 재수신은 중복 tee하지 않는다`() {
        val userId = saveUserId()
        val recorder = Recorder()
        request(userId, recorder)
        val resolved = """{"approvalId":"0K9GVJT2C4AP1","decision":"APPROVED"}"""
        handler.handle(chatId, userId, "테스트", "tool_approval_resolved", resolved, emptyMap(), recorder.callback)

        handler.handle(chatId, userId, "테스트", "tool_approval_resolved", resolved, emptyMap(), recorder.callback)

        assertThat(recorder.calls).hasSize(1)
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.APPROVED)
    }

    @Test
    fun `만료된 승인도 뒤늦게 도착한 resolved로 확정하고 tee한다`() {
        // 만료 직전 성사된 승인은 watchdog이 EXPIRED로 바꾼 뒤 resolved가 도착할 수 있다.
        // AI 이벤트는 "도구가 실제로 실행됐다"는 사실이므로 추정 만료를 덮어써야 한다 —
        // 버리면 도구는 실행됐는데 히스토리에 승인 기록이 없다.
        val userId = saveUserId()
        val recorder = Recorder()
        request(userId, recorder)
        // 전제를 단언해 둔다 — 만료가 안 걸리면 이 테스트는 평범한 PENDING→APPROVED가 되어
        // ToolApproval.resolve의 EXPIRED 허용이 회귀해도 통과한다.
        assertThat(toolApprovalRepository.expireIfPending("0K9GVJT2C4AP1")).isTrue()

        handler.handle(
            chatId,
            userId,
            "테스트",
            "tool_approval_resolved",
            """{"approvalId":"0K9GVJT2C4AP1","decision":"APPROVED"}""",
            emptyMap(),
            recorder.callback,
        )

        assertThat(recorder.calls).hasSize(1)
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.APPROVED)
    }

    @Test
    fun `result는 toolCallId 맵에서 tool을 찾아 summary·status·url로 tee하고 row를 바꾸지 않는다`() {
        val userId = saveUserId()
        val recorder = Recorder()
        request(userId, recorder)

        handler.handle(
            chatId,
            userId,
            "테스트",
            "tool_call_result",
            """{"toolCallId":"tc-1","status":"success","summary":"APP-12 생성됨","url":"https://linear.app/i/APP-12"}""",
            mapOf("tc-1" to "linear.create_issue"),
            recorder.callback,
        )

        assertThat(recorder.calls).containsExactly(
            listOf("APP-12 생성됨", "linear.create_issue", null, "success", "https://linear.app/i/APP-12"),
        )
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `조회 도구는 승인 row 없이 맵의 tool로 result가 귀속된다`() {
        val userId = saveUserId()
        val recorder = Recorder()

        handler.handle(
            chatId,
            userId,
            "테스트",
            "tool_call_result",
            """{"toolCallId":"tc-read","status":"success","summary":"이슈 3건 조회됨"}""",
            mapOf("tc-read" to "linear.list_issues"),
            recorder.callback,
        )

        assertThat(toolApprovalJpaRepository.count()).isZero()
        assertThat(recorder.calls).containsExactly(
            listOf("이슈 3건 조회됨", "linear.list_issues", null, "success", null),
        )
    }

    @Test
    fun `맵에 없는 toolCallId의 result는 unknown으로 fallback한다`() {
        val userId = saveUserId()
        val recorder = Recorder()

        handler.handle(
            chatId,
            userId,
            "테스트",
            "tool_call_result",
            """{"toolCallId":"tc-미등록","status":"success"}""",
            mapOf("tc-1" to "linear.create_issue"),
            recorder.callback,
        )

        assertThat(recorder.calls).containsExactly(listOf("도구 실행 성공", "unknown", null, "success", null))
    }

    @Test
    fun `summary 없는 result는 status 기반 기본 문구로 tee한다`() {
        val userId = saveUserId()
        val recorder = Recorder()

        handler.handle(
            chatId,
            userId,
            "테스트",
            "tool_call_result",
            """{"toolCallId":"tc-1","status":"error"}""",
            emptyMap(),
            recorder.callback,
        )

        assertThat(recorder.calls).containsExactly(listOf("도구 실행 실패", "unknown", null, "error", null))
    }

    @Test
    fun `expirePending은 넘겨받은 승인의 PENDING만 EXPIRED로 바꾼다`() {
        val userId = saveUserId()
        val recorder = Recorder()
        request(userId, recorder, approvalId = "0K9GVJT2C4AP1")
        request(userId, recorder, approvalId = "0K9GVJT2C4AP2")
        request(userId, recorder, approvalId = "0K9GVJT2C4AP3")
        handler.handle(
            chatId,
            userId,
            "테스트",
            "tool_approval_resolved",
            """{"approvalId":"0K9GVJT2C4AP1","decision":"APPROVED"}""",
            emptyMap(),
            recorder.callback,
        )

        handler.expirePending(setOf("0K9GVJT2C4AP1", "0K9GVJT2C4AP2"))

        // 이미 확정된 건은 조건부 UPDATE라 되돌아가지 않는다.
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.APPROVED)
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP2")).status)
            .isEqualTo(ToolApprovalStatus.EXPIRED)
        // 같은 챗이어도 넘기지 않은 승인(= 다른 스트림 것)은 그대로 PENDING이다.
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP3")).status)
            .isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `파싱 실패·필수 필드 누락은 warn 후 no-op이다`() {
        val userId = saveUserId()
        val recorder = Recorder()

        handler.handle(chatId, userId, "테스트", "tool_approval_request", "json 아님", emptyMap(), recorder.callback)
        handler.handle(
            chatId,
            userId,
            "테스트",
            "tool_approval_request",
            """{"approvalId":"0K9GVJT2C4AP1"}""",
            emptyMap(),
            recorder.callback,
        )
        handler.handle(
            chatId,
            userId,
            "테스트",
            "tool_approval_resolved",
            """{"approvalId":"0K9GVJT2C4AP1"}""",
            emptyMap(),
            recorder.callback,
        )
        handler.handle(
            chatId,
            userId,
            "테스트",
            "tool_call_result",
            """{"toolCallId":"tc-1"}""",
            emptyMap(),
            recorder.callback,
        )

        assertThat(toolApprovalJpaRepository.count()).isZero()
        assertThat(recorder.calls).isEmpty()
    }

    @Test
    fun `사라진 채팅의 승인 요청은 등록하지 않는다`() {
        val userId = saveUserId()
        val recorder = Recorder()
        // 대화가 지워진 뒤 도착한 요청을 넣으면, 아무도 안 가리키는 고아 행이 요청자 ID와
        // summary 를 담은 채 남는다. **이제 chat_id 에 진짜 FK 가 걸려 있어** 넣으려 해도
        // DB 가 막지만, 그 앞에서 거르는 것이 이 검사의 주제다.
        agentChatJpaRepository.deleteById(chatId)
        agentChatJpaRepository.flush()

        val registered = request(userId, recorder)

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
        request(userId, Recorder())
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
                ToolApproval.create("0K9GVJT2C4AP2", "0K9GVJT2C4AP9", userId, "linear.create_issue", null),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `extractToolCallId는 tool_call_start와 tool_approval_request의 toolCallId·tool을 추출한다`() {
        assertThat(
            handler.extractToolCallId("tool_call_start", """{"toolCallId":"tc-1","tool":"linear.list_issues"}"""),
        )
            .isEqualTo("tc-1" to "linear.list_issues")
        assertThat(
            handler.extractToolCallId(
                "tool_approval_request",
                """{"approvalId":"0K9GVJT2C4AP1","toolCallId":"tc-2","tool":"linear.create_issue"}""",
            ),
        ).isEqualTo("tc-2" to "linear.create_issue")
        assertThat(handler.extractToolCallId("tool_call_start", """{"toolCallId":"tc-1"}""")).isNull()
        assertThat(handler.extractToolCallId("tool_call_start", "json 아님")).isNull()
    }

    private fun request(
        userId: String,
        recorder: Recorder,
        approvalId: String = "0K9GVJT2C4AP1",
        tool: String = "linear.create_issue",
    ): String? = handler.handle(
        chatId,
        userId,
        "테스트",
        "tool_approval_request",
        """{"approvalId":"$approvalId","toolCallId":"tc-1","tool":"$tool","summary":"Linear 이슈 생성"}""",
        emptyMap(),
        recorder.callback,
    )

    private fun saveUserId(): String {
        val fixture = fixtures.memberWithNote()
        chatId = requireNotNull(
            agentChatJpaRepository.saveAndFlush(
                AgentChat.create(fixture.userId, fixture.workspaceId, "대화"),
            ).id,
        )
        return fixture.userId
    }
}
