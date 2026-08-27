package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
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
    private val startAgentChatTurnHandler: StartAgentChatTurnHandler,
) : AbstractIntegrationTest() {
    /** 승인 등록은 실재하는 채팅을 요구한다 — V30이 `chat_id`에 FK를 걸었다. */
    private lateinit var chatId: String

    /** **그리고 실재하는 턴도 요구한다** — V33 이 `turn_id` 에 FK 를 걸었다. */
    private lateinit var turnId: String

    /** appendTool 호출 기록 — (content, toolName, decision, status, url). */
    private class Recorder {
        val calls = mutableListOf<List<String?>>()

        /** 이 단계가 향한 곳. 링크가 되는 것(회의록·프로젝트)만 실린다. */
        val refs = mutableListOf<List<ScopeRef>?>()
        val callback: (String, String, String?, String?, String?, List<ScopeRef>?) -> Unit =
            { content, toolName, decision, status, url, targets ->
                calls += listOf(content, toolName, decision, status, url)
                refs += targets
            }
    }

    @Test
    fun `tool_approval_request는 PENDING row를 등록하고 tee하지 않는다`() {
        val userId = saveUserId()
        val recorder = Recorder()

        val registered = handler.handle(
            chatId,
            turnId,
            userId,
            "테스트",
            "tool_approval_request",
            """{"approvalId":"0K9GVJT2C4AP1","toolCallId":"tc-1",""" +
                """"tool":"linear.create_issue","summary":"Linear 이슈 생성"}""",
            emptyMap(),
            emptyMap(),
            emptyMap(),
            emptyMap(),
            null,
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
            turnId,
            userId,
            "테스트",
            "tool_approval_resolved",
            """{"approvalId":"0K9GVJT2C4AP1","decision":"APPROVED"}""",
            emptyMap(),
            emptyMap(),
            emptyMap(),
            emptyMap(),
            null,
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
            turnId,
            userId,
            "테스트",
            "tool_approval_resolved",
            """{"approvalId":"0K9GVJT2C4AP0","decision":"REJECTED"}""",
            emptyMap(),
            emptyMap(),
            emptyMap(),
            emptyMap(),
            null,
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
        handler.handle(
            chatId,
            turnId,
            userId,
            "테스트",
            "tool_approval_resolved",
            resolved,
            emptyMap(),
            emptyMap(),
            emptyMap(),
            emptyMap(),
            null,
            recorder.callback,
        )

        handler.handle(
            chatId,
            turnId,
            userId,
            "테스트",
            "tool_approval_resolved",
            resolved,
            emptyMap(),
            emptyMap(),
            emptyMap(),
            emptyMap(),
            null,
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
            turnId,
            userId,
            "테스트",
            "tool_call_result",
            """{"toolCallId":"tc-1","status":"success","summary":"APP-12 생성됨","url":"https://linear.app/i/APP-12"}""",
            mapOf("tc-1" to "linear.create_issue"),
            emptyMap(),
            emptyMap(),
            emptyMap(),
            null,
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
            turnId,
            userId,
            "테스트",
            "tool_call_result",
            """{"toolCallId":"tc-read","status":"success","summary":"이슈 3건 조회됨"}""",
            mapOf("tc-read" to "linear.list_issues"),
            emptyMap(),
            emptyMap(),
            emptyMap(),
            null,
            recorder.callback,
        )

        assertThat(toolApprovalJpaRepository.count()).isZero()
        assertThat(recorder.calls).containsExactly(
            listOf("이슈 3건 조회됨", "linear.list_issues", null, "success", null),
        )
    }

    /**
     * ★ **끝났다고 화면의 글자가 바뀌면 안 된다.**
     *
     * 도는 동안 화면에는 `tool_call_start` 의 한 줄(「회의록 읽기」)이 서 있다. 그런데
     * 히스토리로 넘어가면 이 tee 가 굳힌 TOOL 행이 그 자리를 대신하고, 그 행의 content 가
     * 「도구 실행 성공」이면 **사용자 눈에는 방금 읽던 글자가 딴것으로 치환된다.**
     *
     * 조회 도구의 `tool_call_result` 에는 summary 가 **안 실린다**(ai 가 모델용 덤프를 걷었다).
     * 그래서 이 갈래가 이제 조회의 기본 경로다 — 예외가 아니라.
     *
     * 시작이 말한 것을 그대로 굳힌다. 없을 때만 status 기반 문구로 떨어진다.
     */
    @Test
    fun `summary 없는 result는 시작이 말한 한 줄로 tee한다`() {
        val userId = saveUserId()
        val recorder = Recorder()

        handler.handle(
            chatId,
            turnId,
            userId,
            "테스트",
            "tool_call_result",
            """{"toolCallId":"tc-read","status":"success"}""",
            mapOf("tc-read" to "notes.read"),
            emptyMap(),
            mapOf("tc-read" to "회의록 읽기"),
            emptyMap(),
            null,
            recorder.callback,
        )

        assertThat(recorder.calls).containsExactly(
            listOf("회의록 읽기", "notes.read", null, "success", null),
        )
    }

    /**
     * 시작 라벨이 있어도 **결과가 할 말이 있으면 결과가 이긴다.** 쓰기 도구가 그렇다 —
     * 「APP-1 이슈를 만들었습니다」가 「Linear 이슈 만들기」보다 뒤에 일어난 사실이다.
     */
    @Test
    fun `result에 summary가 있으면 시작 라벨을 안 쓴다`() {
        val userId = saveUserId()
        val recorder = Recorder()

        handler.handle(
            chatId,
            turnId,
            userId,
            "테스트",
            "tool_call_result",
            """{"toolCallId":"tc-w","status":"success","summary":"APP-1 이슈를 만들었습니다"}""",
            mapOf("tc-w" to "linear.create_issue"),
            emptyMap(),
            mapOf("tc-w" to "Linear 이슈 만들기"),
            emptyMap(),
            null,
            recorder.callback,
        )

        assertThat(recorder.calls).containsExactly(
            listOf("APP-1 이슈를 만들었습니다", "linear.create_issue", null, "success", null),
        )
    }

    /**
     * ★ **흐를 때 서 있던 칩이 히스토리에서도 산다.**
     *
     * `tool_call_start` 가 나른 `target` 을 아무도 안 들고 있으면, 턴이 끝나 히스토리로
     * 넘어가는 순간 도구 줄 아래의 회의록 칩과 머리글의 「회의록 N건」이 **사라진다** —
     * 히스토리가 스트림보다 가난해서 마지막 프레임에 화면이 바뀐다.
     *
     * **제목은 안 굳힌다.** 읽을 때 `ScopeRefResolver` 가 지금 제목으로 덮는다.
     */
    @Test
    fun `시작이 가리킨 회의록이 TOOL 행의 refs로 굳는다`() {
        val userId = saveUserId()
        val recorder = Recorder()
        val target = ScopeRef(ScopeRefKind.NOTE, "0HZX2K7M9Q4AF", "주간 배포 회의")

        handler.handle(
            chatId,
            turnId,
            userId,
            "테스트",
            "tool_call_result",
            """{"toolCallId":"tc-read","status":"success"}""",
            mapOf("tc-read" to "notes.read"),
            emptyMap(),
            mapOf("tc-read" to "회의록 읽기"),
            mapOf("tc-read" to target),
            null,
            recorder.callback,
        )

        assertThat(recorder.refs).containsExactly(listOf(target))
    }

    @Test
    fun `가리킨 곳이 없으면 refs도 없다`() {
        val userId = saveUserId()
        val recorder = Recorder()

        handler.handle(
            chatId,
            turnId,
            userId,
            "테스트",
            "tool_call_result",
            """{"toolCallId":"tc-read","status":"success"}""",
            mapOf("tc-read" to "linear.list_teams"),
            emptyMap(),
            emptyMap(),
            emptyMap(),
            null,
            recorder.callback,
        )

        assertThat(recorder.refs).containsExactly(null)
    }

    /**
     * `query` 는 **id 가 없어 링크가 안 된다.** 질의 글자는 이미 라벨에 들어 있으므로
     * (「전사 검색 · "배포"」) 버려도 잃는 것이 없다.
     */
    @Test
    fun `질의 target은 안 굳힌다`() {
        assertThat(
            handler.extractTarget(
                "tool_call_start",
                """{"toolCallId":"tc-1","tool":"transcripts.search","target":{"kind":"query","title":"배포"}}""",
            ),
        ).isNull()
    }

    @Test
    fun `회의록 target은 id와 함께 꺼낸다`() {
        val found = handler.extractTarget(
            "tool_call_start",
            """{"toolCallId":"tc-1","tool":"notes.read",""" +
                """"target":{"kind":"note","id":"0HZX2K7M9Q4AF","title":"주간 배포 회의"}}""",
        )

        assertThat(found).isEqualTo("tc-1" to ScopeRef(ScopeRefKind.NOTE, "0HZX2K7M9Q4AF", null))
    }

    @Test
    fun `맵에 없는 toolCallId의 result는 unknown으로 fallback한다`() {
        val userId = saveUserId()
        val recorder = Recorder()

        handler.handle(
            chatId,
            turnId,
            userId,
            "테스트",
            "tool_call_result",
            """{"toolCallId":"tc-미등록","status":"success"}""",
            mapOf("tc-1" to "linear.create_issue"),
            emptyMap(),
            emptyMap(),
            emptyMap(),
            null,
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
            turnId,
            userId,
            "테스트",
            "tool_call_result",
            """{"toolCallId":"tc-1","status":"error"}""",
            emptyMap(),
            emptyMap(),
            emptyMap(),
            emptyMap(),
            null,
            recorder.callback,
        )

        assertThat(recorder.calls).containsExactly(listOf("도구 실행 실패", "unknown", null, "error", null))
    }

    /**
     * ★ **스트림이 끝났다고 승인을 만료시키지 않는다.** 1차 스트림이 승인 카드로 **정상 종료**
     * 하므로, 예전처럼 끝날 때 잔존 PENDING 을 걷으면 **방금 만든 카드를 스스로 죽인다.**
     * 승인은 사람이 답할 때까지 살고 탈출구는 「중지」 하나다 (APP-487).
     */
    @Test
    fun `등록한 승인은 스트림이 끝나도 PENDING 으로 남는다`() {
        val userId = saveUserId()
        val recorder = Recorder()
        request(userId, recorder)

        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `파싱 실패·필수 필드 누락은 warn 후 no-op이다`() {
        val userId = saveUserId()
        val recorder = Recorder()

        handler.handle(
            chatId,
            turnId,
            userId,
            "테스트",
            "tool_approval_request",
            "json 아님",
            emptyMap(),
            emptyMap(),
            emptyMap(),
            emptyMap(),
            null,
            recorder.callback,
        )
        handler.handle(
            chatId,
            turnId,
            userId,
            "테스트",
            "tool_approval_request",
            """{"approvalId":"0K9GVJT2C4AP1"}""",
            emptyMap(),
            emptyMap(),
            emptyMap(),
            emptyMap(),
            null,
            recorder.callback,
        )
        handler.handle(
            chatId,
            turnId,
            userId,
            "테스트",
            "tool_approval_resolved",
            """{"approvalId":"0K9GVJT2C4AP1"}""",
            emptyMap(),
            emptyMap(),
            emptyMap(),
            emptyMap(),
            null,
            recorder.callback,
        )
        handler.handle(
            chatId,
            turnId,
            userId,
            "테스트",
            "tool_call_result",
            """{"toolCallId":"tc-1"}""",
            emptyMap(),
            emptyMap(),
            emptyMap(),
            emptyMap(),
            null,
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
                ToolApproval.create("0K9GVJT2C4AP2", "0K9GVJT2C4AP9", null, userId, "linear.create_issue", null, null),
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
        turnId,
        userId,
        "테스트",
        "tool_approval_request",
        """{"approvalId":"$approvalId","toolCallId":"tc-1","tool":"$tool","summary":"Linear 이슈 생성"}""",
        emptyMap(),
        emptyMap(),
        emptyMap(),
        emptyMap(),
        null,
        recorder.callback,
    )

    private fun saveUserId(): String {
        val fixture = fixtures.memberWithNote()
        chatId = requireNotNull(
            agentChatJpaRepository.saveAndFlush(
                AgentChat.create(fixture.userId, fixture.workspaceId, "대화"),
            ).id,
        )
        turnId = startAgentChatTurnHandler.start(fixture.userId, chatId, "질문", emptyList()).turnId
        return fixture.userId
    }
}
