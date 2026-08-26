package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.AgentChatMessageJpaRepository
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.TokenEncryptor
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.mockserver.MockServers
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import java.time.Duration
import java.time.Instant

class RelayAgentChatMessageServiceIT(
    private val service: RelayAgentChatMessageService,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val agentChatMessageJpaRepository: AgentChatMessageJpaRepository,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val tokenEncryptor: TokenEncryptor,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val fixtures: Fixtures,
    private val turnRepository: AgentChatTurnRepository,
    private val eventBuffer: AgentChatEventBuffer,
    private val startHandler: StartAgentChatTurnHandler,
) : AbstractIntegrationTest() {
    private val server get() = MockServers.ai

    @Test
    fun `유저 메시지와 assistant 응답을 tee 저장하고 이벤트를 전달한다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                """
                event: message_start
                data: {"chatId":"$chatId","messageId":"m1"}

                event: token
                data: {"delta":"완성"}

                event: message_end
                data: {"messageId":"m1","content":"완성 응답"}

                """.trimIndent(),
            ),
        )
        val watcher = watch(chatId)
        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        assertThat(watcher.names()).containsExactly("message_start", "token", "message_end")
        val saved = messagesOf(chatId)
        assertThat(saved).containsExactly(
            AgentChatMessageRole.USER to "질문",
            AgentChatMessageRole.ASSISTANT to "완성 응답",
        )
    }

    /**
     * ★ **생각이 새로고침 뒤에도 남는다.**
     *
     * `thinking_delta` 가 선으로만 흐르고 아무 데도 안 남으면, 턴이 히스토리로 넘어갈 때
     * **말이 사라지고 도구 뼈대만 남는다** — 사용자가 방금 읽은 문장이 새로고침 한 번에
     * 없어진다 (03-계약 §5).
     *
     * **passthrough 도 유지된다** — 터미널이 아니다. 흐르는 동안은 프레임이 그린다.
     */
    @Test
    fun `생각 문장이 THINKING 행으로 남고 프레임도 그대로 흐른다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                """
                event: thinking_delta
                data: {"text":"전사에서 관련 발화를 찾습니다."}

                event: message_end
                data: {"messageId":"m1","content":"완성 응답"}

                """.trimIndent(),
            ),
        )
        val watcher = watch(chatId)

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        assertThat(watcher.names()).contains("thinking_delta")
        assertThat(messagesOf(chatId)).containsExactly(
            AgentChatMessageRole.USER to "질문",
            AgentChatMessageRole.THINKING to "전사에서 관련 발화를 찾습니다.",
            AgentChatMessageRole.ASSISTANT to "완성 응답",
        )
    }

    /**
     * 공백만 있는 델타는 화면에 아무것도 안 띄운다. 빈 행을 만들 이유가 없다.
     *
     * ★ **턴이 끝까지 가는 것까지 본다.** 「THINKING 행이 없다」만 보면, 거르기를 지웠을 때
     * `appendThinking` 이 불변식(`content.isNotBlank()`)에 걸려 던지고 **릴레이가 그것을 삼켜
     * 턴을 실패시키는** 회귀에서도 통과한다 — 그때도 THINKING 행은 없기 때문이다.
     * 답이 통째로 안 가는 것이 빈 행보다 훨씬 나쁘다.
     */
    @Test
    fun `공백뿐인 생각 델타는 행을 안 만들고 턴은 끝까지 간다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                """
                event: thinking_delta
                data: {"text":"   "}

                event: message_end
                data: {"messageId":"m1","content":"완성 응답"}

                """.trimIndent(),
            ),
        )

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        assertThat(messagesOf(chatId)).containsExactly(
            AgentChatMessageRole.USER to "질문",
            AgentChatMessageRole.ASSISTANT to "완성 응답",
        )
        assertThat(statusOf(turnId)).isEqualTo(AgentChatTurnStatus.COMPLETED)
    }

    /**
     * ★ **범위 밖까지 봤다는 알림이 새로고침을 넘어간다.**
     *
     * 범위가 담장이 아니라 힌트가 되면서(`01-턴 §7`) `refs` 가 **유일한 알림 채널**이 됐다 —
     * 묻는 카드를 없앴으므로 이 값이 안 굳으면 새로고침 뒤 알릴 자리가 아예 없다.
     *
     * **제목은 안 굳힌다.** 조회할 때 재검증이 지금 제목으로 덮으므로, 여기 굳히면 아무도
     * 안 읽는 스냅샷이 남는다.
     */
    @Test
    fun `message_end의 refs가 ASSISTANT 행에 굳는다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                """
                event: message_end
                data: {"messageId":"m1","content":"완성 응답","refs":[{"kind":"note","id":"${fixture.noteId}","title":"주간 배포 회의"}]}

                """.trimIndent(),
            ),
        )

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        assertThat(assistantOf(chatId).refs).containsExactly(ScopeRef(ScopeRefKind.NOTE, fixture.noteId))
    }

    /**
     * ★ **13자리 TSID 가 아니면 버린다.**
     *
     * 우리가 public edge 라 여기서 안 거르면 ai 가 준 값이 그대로 공개 응답에 실린다 —
     * 계약은 외부 식별자를 13자리 TSID 로 못박고 있다. 굳고 나면 되돌릴 자리도 없다.
     */
    @Test
    fun `TSID 가 아닌 근거는 버린다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                """
                event: message_end
                data: {"messageId":"m1","content":"완성 응답","refs":[{"kind":"note","id":"x"}]}

                """.trimIndent(),
            ),
        )

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        assertThat(assistantOf(chatId).refs).isNull()
    }

    /** 배열이 아니면 알림이 통째로 사라진다. 조용히 비우지 않는다. */
    @Test
    fun `refs 가 배열이 아니어도 중계는 계속된다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                """
                event: message_end
                data: {"messageId":"m1","content":"완성 응답","refs":{"kind":"note"}}

                """.trimIndent(),
            ),
        )

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        assertThat(assistantOf(chatId).content).isEqualTo("완성 응답")
        assertThat(assistantOf(chatId).refs).isNull()
    }

    /**
     * ★ **선으로 흐른 문장과 굳은 행이 같아야 한다.**
     *
     * 다듬어 저장하면 새로고침 전후로 문장 경계가 바뀐다 — 화면은 이 값을 이어 붙여 그린다.
     */
    @Test
    fun `생각 문장을 다듬지 않고 원문 그대로 굳힌다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                """
                event: thinking_delta
                data: {"text":"첫 단계 "}

                event: message_end
                data: {"messageId":"m1","content":"완성 응답"}

                """.trimIndent(),
            ),
        )

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        assertThat(messagesOf(chatId)).contains(AgentChatMessageRole.THINKING to "첫 단계 ")
    }

    /**
     * ★ **`asText()` 가 계약 위반을 문장으로 바꾼다.**
     *
     * Jackson 은 `null`·숫자·불리언을 `"null"`·`"123"`·`"true"` 로 **바꿔서** 돌려주고,
     * 그 문자열은 공백이 아니라 엔티티 불변식(`content.isNotBlank()`)도 통과한다 —
     * 새로고침 뒤 **가짜 문장이 과정 레일에 선다.**
     */
    @Test
    fun `문자열이 아닌 생각 델타는 행을 만들지 않는다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                """
                event: thinking_delta
                data: {"text":null}

                event: thinking_delta
                data: {"text":123}

                event: message_end
                data: {"messageId":"m1","content":"완성 응답"}

                """.trimIndent(),
            ),
        )

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        assertThat(messagesOf(chatId)).containsExactly(
            AgentChatMessageRole.USER to "질문",
            AgentChatMessageRole.ASSISTANT to "완성 응답",
        )
        assertThat(statusOf(turnId)).isEqualTo(AgentChatTurnStatus.COMPLETED)
    }

    /** ai 가 종류를 늘려도 server 배포가 안 묶인다. 화면이 못 그리는 것을 굳혀 봐야 소용없다. */
    @Test
    fun `모르는 kind의 근거는 버린다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                """
                event: message_end
                data: {"messageId":"m1","content":"완성 응답","refs":[{"kind":"transcript","id":"${fixture.noteId}"}]}

                """.trimIndent(),
            ),
        )

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        assertThat(assistantOf(chatId).refs).isNull()
    }

    @Test
    fun `error로 끝나면 assistant 응답은 저장하지 않는다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                """
                event: token
                data: {"delta":"부분"}

                event: error
                data: {"code":"LLM_PROVIDER_ERROR","message":"장애"}

                """.trimIndent(),
            ),
        )

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        assertThat(messagesOf(chatId)).containsExactly(AgentChatMessageRole.USER to "질문")
    }

    /** **이 검사 하나가 이 이슈의 이유다.** 예전에는 연결이 곧 턴의 수명이었다. */
    @Test
    fun `구독자가 하나도 없어도 답이 끝까지 만들어진다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                "event: token\ndata: {\"delta\":\"안\"}\n\nevent: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"안녕하세요\"}\n\n",
            ),
        )

        // 탭을 닫은 것과 같은 상태 — 아무도 안 붙어 있다.
        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())

        assertThat(messagesOf(chatId)).contains(AgentChatMessageRole.ASSISTANT to "안녕하세요")
        assertThat(statusOf(turnId)).isEqualTo(AgentChatTurnStatus.COMPLETED)
    }

    /**
     * touch 의 0행이 신호다. 막지 않으면 확정된 턴 위로 이벤트가 계속 쌓이고 **답이 실패한
     * 턴에 저장된다** — 히스토리엔 답이 있는데 배너는 실패다.
     */
    @Test
    fun `밖에서 끝난 턴 위로는 답을 안 쓴다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        turnRepository.settle(turnId, AgentChatTurnStatus.CANCELLED, null, Instant.now())
        server.enqueue(sse("event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"응답\"}\n\n"))

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())

        assertThat(messagesOf(chatId).map { it.second }).doesNotContain("응답")
        assertThat(statusOf(turnId)).isEqualTo(AgentChatTurnStatus.CANCELLED)
    }

    /** 4xx 는 같은 요청을 다시 보내도 또 거절된다 — 화면이 「다시 시도」를 안 그려야 한다. */
    @Test
    fun `스트림을 열기 전 4xx 는 재시도 불가로 굳는다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(MockResponse().setResponseCode(400))

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())

        assertThat(failureOf(turnId)).isEqualTo(TurnFailureCode.UPSTREAM_REJECTED)
    }

    @Test
    fun `terminal 이벤트 없이 끊기면 STREAM_INTERRUPTED 다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(sse("event: token\ndata: {\"delta\":\"안\"}\n\n"))

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())

        assertThat(failureOf(turnId)).isEqualTo(TurnFailureCode.STREAM_INTERRUPTED)
    }

    @Test
    fun `연동 토큰과 워크스페이스와 턴 id 를 AI 요청에 동봉한다`() {
        val fixture = saveFixture()
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnection.create(
                fixture.workspaceId,
                ToolProvider.LINEAR,
                fixture.userId,
                tokenEncryptor.encrypt("linear-access-token"),
                null,
                Instant.now().plusSeconds(3600),
                "read",
            ),
        )
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(sse("event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"응답\"}\n\n"))

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        val request = server.takeRequest()

        val body = request.body.readUtf8()
        // 대화가 워크스페이스에 매달리므로 scope 문자열이 아니라 workspaceId 가 실린다.
        assertThat(body).contains("toolCredentials").contains("linear").contains("linear-access-token")
            .contains(fixture.workspaceId).contains("\"requestedBy\":\"테스트\"")
            // **DB 가 만든 진짜 턴 id 다.** `AgentChatSseClientIT` 는 DTO 를 손으로 지어 넣으므로
            // 「조립하는 쪽이 값을 안 넘긴다」를 못 잡는다 — 그 구간을 여기가 본다 (APP-482).
            .contains("\"turnId\":\"$turnId\"")
    }

    @Test
    fun `워크스페이스에서 제거된 유저는 중계할 수 없다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        memberJpaRepository.deleteAll(
            memberJpaRepository.findAll().filter { it.userId == fixture.userId },
        )

        // **던지지 않는다.** 턴 실행 스레드에서 도므로 던져 봐야 받을 곳이 없다 — 결과는
        // 턴 행과 terminal 프레임으로 나간다.
        val watcher = watch(chatId)
        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())

        assertThat(statusOf(turnId)).isEqualTo(AgentChatTurnStatus.FAILED)
        assertThat(watcher.names()).containsExactly("turn_failed")
        // **질문 행은 남는다.** 예전에는 "탈퇴자 메시지가 히스토리에 안 남는다"가 참이었는데,
        // 그 성질은 tee 가 멤버십 재검증 뒤에 있었기 때문이었다. 이제 질문 행은 턴 행과 함께
        // 먼저 들어간다 — 실행이 어떻게 끝나든 「무엇을 재시도하나」가 남아야 하기 때문이다.
        //
        // 새는 것은 없다: 히스토리 조회가 현재 멤버십을 보므로 그 사람은 이 행을 못 읽고,
        // 워크스페이스 자료는 한 줄도 안 실렸다(중계가 시작조차 못 했다).
        assertThat(messagesOf(chatId)).containsExactly(AgentChatMessageRole.USER to "질문")
    }

    @Test
    fun `워크스페이스에서 제거된 유저는 스트림을 열기 전에 거부된다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        memberJpaRepository.deleteAll(
            memberJpaRepository.findAll().filter { it.userId == fixture.userId },
        )

        // SSE 가 반쯤 열리는 것을 막는 자리다 — 헤더를 쓴 뒤에는 상태 코드로 못 알린다.
        assertThatThrownBy {
            service.requireOwnedChatWithScope(fixture.userId, chatId, emptyList(), emptyList())
        }.isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    /**
     * ★ **승인 카드가 1차 스트림의 마지막 프레임이다.** 뒤에 무엇이 더 와도 릴레이가 거기서
     * 나간다 — 승인 대기를 연결로 버티지 않는다.
     *
     * 답의 나머지 절반(`tool_approval_resolved` · `tool_call_result` · `message_end`)은
     * **승인 클릭이 여는 새 스트림**이 나른다 (APP-487).
     */
    @Test
    fun `승인 카드를 내면 그 프레임까지만 흐르고 릴레이가 나간다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"toolCallId\":\"tc-1\"," +
                    "\"tool\":\"linear.create_issue\"," +
                    "\"summary\":\"Linear 이슈 생성\"}\n\n" +
                    // 뒤에 더 붙여도 안 흐른다.
                    "event: tool_approval_resolved\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"decision\":\"APPROVED\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"완료\"}\n\n",
            ),
        )
        val watcher = watch(chatId)

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        assertThat(watcher.names()).containsExactly("tool_approval_request")
        // **스트림이 끝났다고 만료시키지 않는다** — 그러면 방금 만든 카드를 스스로 죽인다.
        val approval = toolApprovalJpaRepository.findAll().single { it.id == "0K9GVJT2C4AP1" }
        assertThat(approval.status).isEqualTo(ToolApprovalStatus.PENDING)
        assertThat(approval.requestedByUserId).isEqualTo(fixture.userId)
        assertThat(approval.turnId).isEqualTo(turnId)
        assertThat(requireNotNull(turnRepository.findById(turnId)).status)
            .isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
    }

    /**
     * 재개 스트림이 답의 나머지를 나른다. **같은 릴레이 함수를 탄다** — 도구 토큰 재조회와
     * 현재 멤버십 재검증이 딸려온다.
     */
    @Test
    fun `재개 스트림이 확정과 결과와 답을 마저 나른다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        toolApprovalJpaRepository.saveAndFlush(
            ToolApproval.create(
                "0K9GVJT2C4AP1",
                chatId,
                turnId,
                fixture.userId,
                "linear.create_issue",
                "Linear 이슈 생성",
                null,
            ),
        )
        server.enqueue(
            sse(
                "event: tool_approval_resolved\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"decision\":\"APPROVED\"}\n\n" +
                    "event: tool_call_result\ndata: {\"toolCallId\":\"tc-1\",\"status\":\"success\"," +
                    "\"summary\":\"APP-12 생성됨\",\"url\":\"https://linear.app/i/APP-12\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"완료\"}\n\n",
            ),
        )
        val watcher = watch(chatId)

        service.relay(
            fixture.userId,
            chatId,
            turnId,
            "질문",
            emptyList(),
            resumeApprovalId = "0K9GVJT2C4AP1",
            decision = "APPROVED",
        )

        // **재개는 승인 엔드포인트로 간다** — 메시지 엔드포인트가 아니다.
        val resumed = server.takeRequest()
        assertThat(resumed.path)
            .isEqualTo("/internal/v1/agent-chats/$chatId/approvals/0K9GVJT2C4AP1/resolve")
        // **재개도 같은 턴이다.** 여기가 비면 승인 뒤 절반이 ai 로그에서 앞 절반과 안 이어진다.
        assertThat(resumed.body.readUtf8()).contains("\"turnId\":\"$turnId\"")
        assertThat(watcher.names())
            .containsExactly("tool_approval_resolved", "tool_call_result", "message_end")
        assertThat(toolApprovalJpaRepository.findAll().single { it.id == "0K9GVJT2C4AP1" }.status)
            .isEqualTo(ToolApprovalStatus.APPROVED)
        assertThat(messagesOf(chatId).map { it.first }).containsExactly(
            AgentChatMessageRole.USER,
            AgentChatMessageRole.TOOL,
            AgentChatMessageRole.TOOL,
            AgentChatMessageRole.ASSISTANT,
        )
    }

    /**
     * 조회 도구는 승인 없이 흐르고, 그 뒤 승인 카드가 나오면 **거기서 1차 스트림이 끝난다.**
     * 조회 결과의 귀속은 그 전까지 이미 끝나 있어야 한다 — 승인 도구와 섞여도 각자 붙는다.
     */
    @Test
    fun `조회 도구는 승인 없이 귀속되고 승인 카드에서 1차 스트림이 끝난다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                "event: tool_call_start\n" +
                    "data: {\"toolCallId\":\"tc-read\",\"tool\":\"linear.list_issues\"}\n\n" +
                    "event: tool_call_result\n" +
                    "data: {\"toolCallId\":\"tc-read\",\"status\":\"success\",\"summary\":\"이슈 3건 조회됨\"}\n\n" +
                    "event: tool_call_start\n" +
                    "data: {\"toolCallId\":\"tc-write\",\"tool\":\"linear.create_issue\"," +
                    "\"args\":{\"title\":\"배포 게이트\"}}\n\n" +
                    "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"toolCallId\":\"tc-write\"," +
                    "\"tool\":\"linear.create_issue\"," +
                    "\"summary\":\"Linear 이슈 생성\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"완료\"}\n\n",
            ),
        )

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        // 조회 도구(linear.list_issues)는 승인 row를 만들지 않는다 — 0K9GVJT2C4AP1만 남는다.
        assertThat(toolApprovalJpaRepository.findAll().map { it.id }).containsExactly("0K9GVJT2C4AP1")
        // **인자는 `tool_call_start` 하나로만 온다.** 승인 등록이 `toolCallId` 로 찾아 굳힌다.
        assertThat(toolApprovalJpaRepository.findAll().single().args).contains("배포 게이트")
        val tools = agentChatMessageJpaRepository.findAll()
            .filter { it.chatId == chatId && it.role == AgentChatMessageRole.TOOL }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
            .map { listOf(it.content, it.toolName, it.toolDecision, it.toolStatus) }
        // 승인 확정과 쓰기 결과는 **재개 스트림**이 나른다. 여기까지가 1차다.
        assertThat(tools).containsExactly(
            listOf("이슈 3건 조회됨", "linear.list_issues", null, "success"),
        )
    }

    /**
     * ★ **승인 카드를 내면 릴레이가 나간다.** 사람을 기다리는 시간은 연결이 버티는 시간보다
     * 길어서, 한 연결로 기다리면 프록시 타임아웃 하나에 턴이 죽고 그 대기가 릴레이 슬롯을 먹어
     * **대기 상한이 제품 판단이 아니라 연결 예산이 된다.**
     *
     * 그리고 **스트림이 끝났다고 승인을 만료시키지 않는다** — 그러면 방금 만든 카드를 스스로
     * 죽인다. 예전에는 여기서 걷었고, 그 코드가 이 설계에서 정확히 반대 동작이 됐다.
     */
    @Test
    fun `승인 카드를 내면 릴레이가 나가고 턴이 승인 대기로 선다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                "event: tool_call_start\n" +
                    "data: {\"toolCallId\":\"tc-1\",\"tool\":\"linear.create_issue\"," +
                    "\"args\":{\"title\":\"배포 게이트\"}}\n\n" +
                    "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4APM\",\"toolCallId\":\"tc-1\"," +
                    "\"tool\":\"linear.create_issue\"}\n\n" +
                    // 뒤에 더 붙여도 릴레이가 승인 카드에서 이미 나간다.
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"응답\"}\n\n",
            ),
        )

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        assertThat(requireNotNull(turnRepository.findById(turnId)).status)
            .isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
        val approval = requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4APM"))
        assertThat(approval.status).isEqualTo(ToolApprovalStatus.PENDING)
        // **승인은 자기 턴을 든다.** 대화에만 매달면 중지된 턴의 고아 카드가 남의 턴을 재개시킨다.
        assertThat(approval.turnId).isEqualTo(turnId)
        // **인자는 `tool_call_start` 하나로만 온다.** 카드가 무엇을 승인하는지 말할 수 있게 굳힌다.
        assertThat(approval.args).contains("배포 게이트")
    }

    private fun saveFixture() = fixtures.memberWithNote()

    private fun saveChat(f: MemberWithNote): String = requireNotNull(
        agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, "대화")).id,
    )

    /**
     * **프로덕션과 같은 경로로 준비한다.** 턴 행을 직접 넣으면 질문 행이 없어서, 릴레이가
     * 질문을 저장하지 않는다는 사실이 검사에 안 보인다 — 그 저장은 턴 생성과 한 트랜잭션이다.
     */
    private fun startTurn(f: MemberWithNote, chatId: String): String =
        startHandler.start(f.userId, chatId, "질문", emptyList()).turnId

    /**
     * 릴레이가 흘려보낸 프레임을 이름 순서로 모은다. 예전의 `onEvent` 콜백을 대신한다.
     *
     * **중계 전에 붙여야 한다** — 끝난 뒤에 붙으면 종료 프레임 뒤부터 재생하므로 아무것도 안 온다.
     */
    private fun watch(chatId: String) = eventBuffer.subscribe(chatId)

    private fun AgentChatEventBuffer.Subscription.names(): List<String> =
        use { generateSequence { it.poll(Duration.ZERO) }.map { event -> event.name }.toList() }

    private fun statusOf(turnId: String) = requireNotNull(turnRepository.findById(turnId)).status

    private fun failureOf(turnId: String) = requireNotNull(turnRepository.findById(turnId)).failureCode

    private fun assistantOf(chatId: String) = agentChatMessageJpaRepository.findAll()
        .first { it.chatId == chatId && it.role == AgentChatMessageRole.ASSISTANT }

    private fun messagesOf(chatId: String): List<Pair<AgentChatMessageRole, String>> =
        agentChatMessageJpaRepository.findAll()
            .filter { it.chatId == chatId }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
            .map { it.role to it.content }

    private fun sse(body: String): MockResponse =
        MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)
}
