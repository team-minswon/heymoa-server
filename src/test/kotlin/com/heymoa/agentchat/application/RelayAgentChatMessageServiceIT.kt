package com.heymoa.agentchat.application

import com.heymoa.agentchat.MemberFixture
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.AgentChatMessageJpaRepository
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import com.heymoa.agentchat.saveMemberWithNote
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.TokenEncryptor
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.time.Instant

class RelayAgentChatMessageServiceIT(
    private val service: RelayAgentChatMessageService,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val agentChatMessageJpaRepository: AgentChatMessageJpaRepository,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val tokenEncryptor: TokenEncryptor,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `유저 메시지와 assistant 응답을 tee 저장하고 이벤트를 전달한다`() {
        val fixture = saveFixture()
        val chatId = saveNoteChat(fixture)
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
        val events = mutableListOf<String>()

        service.relay(fixture.userId, chatId, "질문") { name, _ -> events.add(name) }
        server.takeRequest()

        assertThat(events).containsExactly("message_start", "token", "message_end")
        val saved = messagesOf(chatId)
        assertThat(saved).containsExactly(
            AgentChatMessageRole.USER to "질문",
            AgentChatMessageRole.ASSISTANT to "완성 응답",
        )
    }

    @Test
    fun `error로 끝나면 assistant 응답은 저장하지 않는다`() {
        val fixture = saveFixture()
        val chatId = saveNoteChat(fixture)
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

        service.relay(fixture.userId, chatId, "질문") { _, _ -> }
        server.takeRequest()

        assertThat(messagesOf(chatId)).containsExactly(AgentChatMessageRole.USER to "질문")
    }

    @Test
    fun `노트 채팅은 워크스페이스 연동 토큰을 AI 요청에 동봉한다`() {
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
        val chatId = saveNoteChat(fixture)
        server.enqueue(sse("event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"응답\"}\n\n"))

        service.relay(fixture.userId, chatId, "질문") { _, _ -> }
        val request = server.takeRequest()

        val body = request.body.readUtf8()
        assertThat(body).contains("toolCredentials").contains("linear").contains("linear-access-token")
    }

    @Test
    fun `워크스페이스에서 제거된 유저는 노트 채팅을 중계할 수 없다`() {
        val fixture = saveFixture()
        val chatId = saveNoteChat(fixture)
        memberJpaRepository.deleteAll(
            memberJpaRepository.findAll().filter { it.userId == fixture.userId },
        )

        org.assertj.core.api.Assertions.assertThatThrownBy {
            service.relay(fixture.userId, chatId, "질문") { _, _ -> }
        }.isInstanceOf(com.heymoa.workspace.application.exception.WorkspaceNotFoundException::class.java)

        // 스트림을 열기 전 fail-fast 경로도 같은 이유로 거부한다 (SSE 반쯤 열림 방지)
        org.assertj.core.api.Assertions.assertThatThrownBy {
            service.requireOwnedChat(fixture.userId, chatId)
        }.isInstanceOf(com.heymoa.workspace.application.exception.WorkspaceNotFoundException::class.java)

        // 크리덴셜 빌드(멤버십 재검증)가 tee보다 먼저라 탈퇴자 메시지는 히스토리에 남지 않는다
        assertThat(messagesOf(chatId)).isEmpty()
    }

    @Test
    fun `워크스페이스 스코프 채팅도 워크스페이스 토큰을 동봉하고 scope 메타를 보낸다`() {
        val f = saveFixture()
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnection.create(
                f.workspaceId,
                ToolProvider.LINEAR,
                f.userId,
                tokenEncryptor.encrypt("linear-access-token"),
                null,
                Instant.now().plusSeconds(3600),
                "read",
            ),
        )
        val chatId = saveWorkspaceChat(f)
        server.enqueue(sse("event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"응답\"}\n\n"))

        service.relay(f.userId, chatId, "질문") { _, _ -> }
        val body = server.takeRequest().body.readUtf8()

        assertThat(body).contains("linear-access-token")
            .contains("\"scope\":\"workspace\"").contains(f.workspaceId).contains("\"requestedBy\":\"테스트\"")
    }

    @Test
    fun `워크스페이스에서 제거된 유저는 워크스페이스 스코프 채팅도 중계할 수 없다`() {
        val fixture = saveFixture()
        val chatId = saveWorkspaceChat(fixture)
        memberJpaRepository.deleteAll(
            memberJpaRepository.findAll().filter { it.userId == fixture.userId },
        )

        org.assertj.core.api.Assertions.assertThatThrownBy {
            service.relay(fixture.userId, chatId, "질문") { _, _ -> }
        }.isInstanceOf(com.heymoa.workspace.application.exception.WorkspaceNotFoundException::class.java)

        org.assertj.core.api.Assertions.assertThatThrownBy {
            service.requireOwnedChat(fixture.userId, chatId)
        }.isInstanceOf(com.heymoa.workspace.application.exception.WorkspaceNotFoundException::class.java)

        assertThat(messagesOf(chatId)).isEmpty()
    }

    @Test
    fun `승인 이벤트를 등록·확정하고 TOOL 메시지를 tee 저장한다`() {
        val fixture = saveFixture()
        val chatId = saveNoteChat(fixture)
        server.enqueue(
            sse(
                "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"ap-1\",\"toolCallId\":\"tc-1\",\"tool\":\"linear.create_issue\"," +
                    "\"summary\":\"Linear 이슈 생성\"}\n\n" +
                    "event: tool_approval_resolved\ndata: {\"approvalId\":\"ap-1\",\"decision\":\"APPROVED\"}\n\n" +
                    "event: tool_call_result\ndata: {\"toolCallId\":\"tc-1\",\"status\":\"success\"," +
                    "\"summary\":\"APP-12 생성됨\",\"url\":\"https://linear.app/i/APP-12\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"완료\"}\n\n",
            ),
        )
        val events = mutableListOf<String>()

        service.relay(fixture.userId, chatId, "질문") { name, _ -> events.add(name) }
        server.takeRequest()

        assertThat(events)
            .containsExactly("tool_approval_request", "tool_approval_resolved", "tool_call_result", "message_end")
        val approval = toolApprovalJpaRepository.findAll().single { it.id == "ap-1" }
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
        val chatId = saveNoteChat(fixture)
        server.enqueue(
            sse(
                "event: tool_call_start\n" +
                    "data: {\"toolCallId\":\"tc-read\",\"tool\":\"linear.list_issues\"}\n\n" +
                    "event: tool_call_result\n" +
                    "data: {\"toolCallId\":\"tc-read\",\"status\":\"success\",\"summary\":\"이슈 3건 조회됨\"}\n\n" +
                    "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"ap-1\",\"toolCallId\":\"tc-write\",\"tool\":\"linear.create_issue\"," +
                    "\"summary\":\"Linear 이슈 생성\"}\n\n" +
                    "event: tool_approval_resolved\ndata: {\"approvalId\":\"ap-1\",\"decision\":\"APPROVED\"}\n\n" +
                    "event: tool_call_result\n" +
                    "data: {\"toolCallId\":\"tc-write\",\"status\":\"success\",\"summary\":\"APP-12 생성됨\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"완료\"}\n\n",
            ),
        )

        service.relay(fixture.userId, chatId, "질문") { _, _ -> }
        server.takeRequest()

        // 조회 도구(linear.list_issues)는 승인 row를 만들지 않는다 — ap-1만 남는다.
        assertThat(toolApprovalJpaRepository.findAll().map { it.id }).containsExactly("ap-1")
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
        val chatId = saveNoteChat(fixture)
        toolApprovalJpaRepository.saveAndFlush(
            ToolApproval.create("ap-other", chatId, fixture.userId, "linear.create_issue", null),
        )
        server.enqueue(
            sse(
                "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"ap-mine\",\"toolCallId\":\"tc-1\",\"tool\":\"linear.create_issue\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"응답\"}\n\n",
            ),
        )

        service.relay(fixture.userId, chatId, "질문") { _, _ -> }
        server.takeRequest()

        // 이 스트림이 등록한 것만 만료된다.
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("ap-mine")).status)
            .isEqualTo(ToolApprovalStatus.EXPIRED)
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("ap-other")).status)
            .isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `이벤트 없이 comment만 흐르는 구간에서는 web으로 heartbeat를 내보낸다`() {
        // 승인 대기 구간이 그렇다. upstream keepalive는 이 서버가 소비하므로, 따로 발행하지 않으면
        // web 방향으로는 한 바이트도 나가지 않아 중간 프록시의 유휴 타임아웃에 끊긴다.
        val fixture = saveFixture()
        val chatId = saveNoteChat(fixture)
        server.enqueue(
            sse(": ping\n\n".repeat(3) + "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"응답\"}\n\n"),
        )
        var heartbeats = 0

        // 20초 스로틀을 실시간으로 기다리지 않도록 간격을 0으로 줄여 발행 경로만 태운다.
        service.relay(
            fixture.userId,
            chatId,
            "질문",
            onHeartbeat = { heartbeats++ },
            heartbeatIntervalSeconds = 0L,
        ) { _, _ -> }
        server.takeRequest()

        assertThat(heartbeats).isPositive()
    }

    @Test
    fun `토큰이 흐르는 정상 스트림에는 heartbeat를 섞지 않는다`() {
        val fixture = saveFixture()
        val chatId = saveNoteChat(fixture)
        server.enqueue(
            sse(
                "event: token\ndata: {\"delta\":\"안\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"안녕\"}\n\n",
            ),
        )
        var heartbeats = 0

        // 계약 간격(20초) 그대로. 이벤트 전송마다 스로틀이 리셋되므로 트래픽이 있는 구간엔 comment가 없다.
        service.relay(fixture.userId, chatId, "질문", onHeartbeat = { heartbeats++ }) { _, _ -> }
        server.takeRequest()

        assertThat(heartbeats).isZero()
    }

    private fun saveFixture() = saveMemberWithNote(
        workspaceJpaRepository,
        userJpaRepository,
        memberJpaRepository,
        projectJpaRepository,
        noteJpaRepository,
    )

    private fun saveNoteChat(f: MemberFixture): String = requireNotNull(
        agentChatJpaRepository.saveAndFlush(AgentChat.createNoteScope(f.userId, f.workspaceId, f.noteId, "대화")).id,
    )

    private fun saveWorkspaceChat(f: MemberFixture): String = requireNotNull(
        agentChatJpaRepository.saveAndFlush(AgentChat.createWorkspaceScope(f.userId, f.workspaceId, "대화")).id,
    )

    private fun messagesOf(chatId: String): List<Pair<AgentChatMessageRole, String>> =
        agentChatMessageJpaRepository.findAll()
            .filter { it.chatId == chatId }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
            .map { it.role to it.content }

    private fun sse(body: String): MockResponse =
        MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)

    companion object {
        private val server = MockWebServer().apply { start() }

        @JvmStatic
        @DynamicPropertySource
        fun aiEndpoint(registry: DynamicPropertyRegistry) {
            registry.add("analysis.ai.base-url") { server.url("/").toString() }
        }

        @JvmStatic
        @AfterAll
        fun shutdown() {
            server.shutdown()
        }
    }
}
