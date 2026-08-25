package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurnStatus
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
    fun `연동 토큰과 워크스페이스를 AI 요청에 동봉한다`() {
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

    @Test
    fun `승인 이벤트를 등록·확정하고 TOOL 메시지를 tee 저장한다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"toolCallId\":\"tc-1\"," +
                    "\"tool\":\"linear.create_issue\"," +
                    "\"summary\":\"Linear 이슈 생성\"}\n\n" +
                    "event: tool_approval_resolved\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"decision\":\"APPROVED\"}\n\n" +
                    "event: tool_call_result\ndata: {\"toolCallId\":\"tc-1\",\"status\":\"success\"," +
                    "\"summary\":\"APP-12 생성됨\",\"url\":\"https://linear.app/i/APP-12\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"완료\"}\n\n",
            ),
        )
        val watcher = watch(chatId)
        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        assertThat(watcher.names())
            .containsExactly("tool_approval_request", "tool_approval_resolved", "tool_call_result", "message_end")
        val approval = toolApprovalJpaRepository.findAll().single { it.id == "0K9GVJT2C4AP1" }
        assertThat(approval.status).isEqualTo(ToolApprovalStatus.APPROVED)
        assertThat(approval.requestedByUserId).isEqualTo(fixture.userId)
        assertThat(messagesOf(chatId).map { it.first }).containsExactly(
            AgentChatMessageRole.USER,
            AgentChatMessageRole.TOOL,
            AgentChatMessageRole.TOOL,
            AgentChatMessageRole.ASSISTANT,
        )
        val tools = agentChatMessageJpaRepository.findAll()
            .filter { it.chatId == chatId && it.role == AgentChatMessageRole.TOOL }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
            .map { listOf(it.content, it.toolName, it.toolDecision, it.toolStatus, it.toolUrl) }
        assertThat(tools[0]).containsExactly(
            "테스트님이 승인 → Linear 이슈 생성",
            "linear.create_issue",
            "APPROVED",
            null,
            null,
        )
        assertThat(tools[1]).containsExactly(
            "APP-12 생성됨",
            "linear.create_issue",
            null,
            "success",
            "https://linear.app/i/APP-12",
        )
    }

    @Test
    fun `조회 도구는 승인 없이 tool_call_start의 tool로 result가 귀속되고, 승인 도구와 섞여도 각자 귀속된다`() {
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        server.enqueue(
            sse(
                "event: tool_call_start\n" +
                    "data: {\"toolCallId\":\"tc-read\",\"tool\":\"linear.list_issues\"}\n\n" +
                    "event: tool_call_result\n" +
                    "data: {\"toolCallId\":\"tc-read\",\"status\":\"success\",\"summary\":\"이슈 3건 조회됨\"}\n\n" +
                    "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"toolCallId\":\"tc-write\"," +
                    "\"tool\":\"linear.create_issue\"," +
                    "\"summary\":\"Linear 이슈 생성\"}\n\n" +
                    "event: tool_approval_resolved\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"decision\":\"APPROVED\"}\n\n" +
                    "event: tool_call_result\n" +
                    "data: {\"toolCallId\":\"tc-write\",\"status\":\"success\",\"summary\":\"APP-12 생성됨\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"완료\"}\n\n",
            ),
        )

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        // 조회 도구(linear.list_issues)는 승인 row를 만들지 않는다 — 0K9GVJT2C4AP1만 남는다.
        assertThat(toolApprovalJpaRepository.findAll().map { it.id }).containsExactly("0K9GVJT2C4AP1")
        val tools = agentChatMessageJpaRepository.findAll()
            .filter { it.chatId == chatId && it.role == AgentChatMessageRole.TOOL }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
            .map { listOf(it.content, it.toolName, it.toolDecision, it.toolStatus) }
        assertThat(tools).containsExactly(
            listOf("이슈 3건 조회됨", "linear.list_issues", null, "success"),
            listOf("테스트님이 승인 → Linear 이슈 생성", "linear.create_issue", "APPROVED", null),
            listOf("APP-12 생성됨", "linear.create_issue", null, "success"),
        )
    }

    @Test
    fun `스트림이 끝나도 같은 챗의 다른 스트림이 등록한 승인은 PENDING으로 남는다`() {
        // 개인 챗봇은 같은 chatId에 동시 스트림이 가능하다(공유와 달리 잠금 없음). chatId 전체를
        // 만료시키면 아직 대기 중인 다른 스트림의 승인이 죽어 그 유저의 승인 응답이 404가 된다.
        val fixture = saveFixture()
        val chatId = saveChat(fixture)
        val turnId = startTurn(fixture, chatId)
        toolApprovalJpaRepository.saveAndFlush(
            ToolApproval.create("0K9GVJT2C4APN", chatId, fixture.userId, "linear.create_issue", null),
        )
        server.enqueue(
            sse(
                "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4APM\",\"toolCallId\":\"tc-1\"," +
                    "\"tool\":\"linear.create_issue\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"응답\"}\n\n",
            ),
        )

        service.relay(fixture.userId, chatId, turnId, "질문", emptyList())
        server.takeRequest()

        // 이 스트림이 등록한 것만 만료된다.
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4APM")).status)
            .isEqualTo(ToolApprovalStatus.EXPIRED)
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4APN")).status)
            .isEqualTo(ToolApprovalStatus.PENDING)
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

    private fun messagesOf(chatId: String): List<Pair<AgentChatMessageRole, String>> =
        agentChatMessageJpaRepository.findAll()
            .filter { it.chatId == chatId }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
            .map { it.role to it.content }

    private fun sse(body: String): MockResponse =
        MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)
}
