package com.heymoa.agentchat.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.agentchat.application.CreateAgentChatService
import com.heymoa.agentchat.application.GetActiveAgentChatService
import com.heymoa.agentchat.application.GetAgentChatMessagesService
import com.heymoa.agentchat.application.RelayAgentChatMessageService
import com.heymoa.agentchat.application.ResolveToolApprovalService
import com.heymoa.agentchat.application.dto.AgentChatMessageResult
import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.application.dto.GetActiveAgentChatQuery
import com.heymoa.agentchat.application.dto.ToolEventResult
import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.toolEventFields
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.ninjasquad.springmockk.MockkBean
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.core.task.TaskExecutor
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.concurrent.ScheduledExecutorService

@WebMvcTest(AgentChatController::class)
class AgentChatControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var createAgentChatService: CreateAgentChatService

    @MockkBean
    private lateinit var getActiveAgentChatService: GetActiveAgentChatService

    @MockkBean
    private lateinit var getAgentChatMessagesService: GetAgentChatMessagesService

    @MockkBean
    private lateinit var relayAgentChatMessageService: RelayAgentChatMessageService

    @MockkBean
    private lateinit var resolveToolApprovalService: ResolveToolApprovalService

    @MockkBean(name = "agentChatSseExecutor")
    private lateinit var taskExecutor: TaskExecutor

    @MockkBean(name = "agentChatHeartbeatScheduler")
    private lateinit var heartbeatScheduler: ScheduledExecutorService

    private val chatId = "0K9GVJT2C4Q2A"
    private val approvalId = "0K9GVJT2C4Q7F"

    // 같은 operation의 모든 테스트에서 동일해야 한다.
    private val historyDescription =
        "채팅 세션의 표시용 메시지를 시간순 조회한다. TOOL 메시지는 승인/도구 실행 기록(toolEvent)을 포함한다."

    @Test
    @WithMockMember
    fun `노트 스코프 채팅 세션을 생성한다`() {
        every {
            createAgentChatService(
                DocsFixtures.MEMBER_ID,
                CreateAgentChatCommand(AgentChatScope.NOTE, null, DocsFixtures.NOTE_ID, "회의 후속"),
            )
        } returns
            AgentChatResult(
                chatId,
                AgentChatScope.NOTE,
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.NOTE_ID,
                "회의 후속",
                Instant.parse("2026-07-22T00:00:00Z"),
            )

        mockMvc.perform(
            post("/v1/agent-chats")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"scope":"note","noteId":"${DocsFixtures.NOTE_ID}","title":"회의 후속"}"""),
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.chatId").value(chatId))
            .andExpect(jsonPath("$.data.scope").value("note"))
            .andExpect(jsonPath("$.data.workspaceId").value(nullValue()))
            .andDo(
                document(
                    identifier = "createAgentChat_Success",
                    resourceDetails = agentChatResource(
                        "채팅 세션 생성",
                        "agent 채팅 세션을 생성한다. scope가 컨텍스트 범위를 정한다 " +
                            "(workspace: workspaceId 필수, note: noteId 필수). " +
                            "대상별 활성 세션은 1개이며, 생성된 세션이 그 대상의 새 활성 세션이 된다.",
                        "CreateAgentChatV2Request",
                        "AgentChatV2Response",
                    ),
                    snippets = arrayOf(
                        requestFields(*createAgentChatRequestFields().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *agentChatV2ResponseFields(
                                    scopeExample = "note",
                                    title = "회의 후속",
                                ).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            createAgentChatService(
                DocsFixtures.MEMBER_ID,
                CreateAgentChatCommand(AgentChatScope.NOTE, null, DocsFixtures.NOTE_ID, "회의 후속"),
            )
        }
    }

    @Test
    @WithMockMember
    fun `워크스페이스 스코프 채팅 세션을 생성한다`() {
        // 같은 operation identifier(createAgentChat_Success)에는 example 1개만 병합되므로
        // workspace scope는 문서화하지 않고 body 검증만 한다.
        every {
            createAgentChatService(
                DocsFixtures.MEMBER_ID,
                CreateAgentChatCommand(AgentChatScope.WORKSPACE, DocsFixtures.WORKSPACE_ID, null, "워크스페이스 질문"),
            )
        } returns
            AgentChatResult(
                chatId,
                AgentChatScope.WORKSPACE,
                DocsFixtures.WORKSPACE_ID,
                null,
                "워크스페이스 질문",
                Instant.parse("2026-07-22T00:00:00Z"),
            )

        mockMvc.perform(
            post("/v1/agent-chats")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"scope":"workspace","workspaceId":"${DocsFixtures.WORKSPACE_ID}","title":"워크스페이스 질문"}""",
                ),
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.scope").value("workspace"))
            .andExpect(jsonPath("$.data.workspaceId").value(DocsFixtures.WORKSPACE_ID))
            .andExpect(jsonPath("$.data.noteId").value(nullValue()))

        verify(exactly = 1) {
            createAgentChatService(
                DocsFixtures.MEMBER_ID,
                CreateAgentChatCommand(AgentChatScope.WORKSPACE, DocsFixtures.WORKSPACE_ID, null, "워크스페이스 질문"),
            )
        }
    }

    @Test
    @WithMockMember
    fun `scope와 대상 식별자가 일치하지 않으면 400을 응답한다`() {
        mockMvc.perform(
            post("/v1/agent-chats")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"scope":"workspace","title":"워크스페이스 질문"}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "createAgentChat_BadRequest",
                    resourceDetails = agentChatResource(
                        "채팅 세션 생성",
                        "scope와 대상 식별자가 일치하지 않으면 400으로 응답한다 " +
                            "(workspace→workspaceId 필수, note→noteId 필수).",
                        "CreateAgentChatV2Request",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        requestFields(*createAgentChatRequestFields().toTypedArray()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { createAgentChatService(any(), any()) }
    }

    @Test
    @WithMockMember
    fun `채팅 생성 시 연결할 노트가 없으면 404를 응답한다`() {
        every { createAgentChatService(any(), any()) } throws NoteNotFoundException()

        mockMvc.perform(
            post("/v1/agent-chats")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"scope":"note","noteId":"${DocsFixtures.NOTE_ID}","title":"회의 후속"}"""),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "createAgentChat_NoteNotFoundException",
                    resourceDetails = agentChatResource(
                        "채팅 세션 생성",
                        "연결할 노트에 접근할 수 없으면 404로 응답한다.",
                        "CreateAgentChatV2Request",
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `채팅 생성 시 호출자가 워크스페이스 멤버가 아니면 404를 응답한다`() {
        // 비멤버에게는 403이 아니라 404로 응답해 워크스페이스 존재 여부를 은닉한다.
        every { createAgentChatService(any(), any()) } throws WorkspaceNotFoundException()

        mockMvc.perform(
            post("/v1/agent-chats")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"scope":"workspace","workspaceId":"${DocsFixtures.WORKSPACE_ID}","title":"워크스페이스 질문"}""",
                ),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "createAgentChat_WorkspaceNotFoundException",
                    resourceDetails = agentChatResource(
                        "채팅 세션 생성",
                        "호출자가 연결할 워크스페이스의 멤버가 아니면 워크스페이스 존재 여부를 " +
                            "은닉하기 위해 404로 응답한다.",
                        "CreateAgentChatV2Request",
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `채팅 생성 시 노트가 속한 프로젝트를 찾을 수 없으면 404를 응답한다`() {
        every { createAgentChatService(any(), any()) } throws ProjectNotFoundException()

        mockMvc.perform(
            post("/v1/agent-chats")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"scope":"note","noteId":"${DocsFixtures.NOTE_ID}","title":"회의 후속"}"""),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("PROJECT_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "createAgentChat_ProjectNotFoundException",
                    resourceDetails = agentChatResource(
                        "채팅 세션 생성",
                        "연결할 노트가 속한 프로젝트를 찾을 수 없으면 404로 응답한다.",
                        "CreateAgentChatV2Request",
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `워크스페이스 스코프 활성 세션을 조회한다`() {
        every {
            getActiveAgentChatService(
                DocsFixtures.MEMBER_ID,
                GetActiveAgentChatQuery(AgentChatScope.WORKSPACE, DocsFixtures.WORKSPACE_ID, null),
            )
        } returns
            AgentChatResult(
                chatId,
                AgentChatScope.WORKSPACE,
                DocsFixtures.WORKSPACE_ID,
                null,
                "워크스페이스 질문",
                Instant.parse("2026-07-22T00:00:00Z"),
            )

        mockMvc.perform(
            get("/v1/agent-chats/active")
                .param("scope", "workspace")
                .param("workspaceId", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.chatId").value(chatId))
            .andExpect(jsonPath("$.data.scope").value("workspace"))
            .andExpect(jsonPath("$.data.noteId").value(nullValue()))
            .andDo(
                document(
                    identifier = "getActiveAgentChat_Success",
                    resourceDetails = agentChatResource(
                        "활성 세션 조회",
                        "현재 유저의 활성 세션을 조회한다(새로고침 후 대화 복원용). " +
                            "스코프 대상별 최근 활성 세션 1개를 반환하며, 없으면 data가 null이다.",
                        responseSchema = "AgentChatV2NullableResponse",
                    ),
                    snippets = arrayOf(
                        queryParameters(*activeQueryParameters().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *agentChatV2ResponseFields(
                                    scopeExample = "workspace",
                                    title = "워크스페이스 질문",
                                ).toTypedArray(),
                                dataNullable = true,
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            getActiveAgentChatService(
                DocsFixtures.MEMBER_ID,
                GetActiveAgentChatQuery(AgentChatScope.WORKSPACE, DocsFixtures.WORKSPACE_ID, null),
            )
        }
    }

    @Test
    @WithMockMember
    fun `노트 스코프에 활성 세션이 없으면 데이터가 null이다`() {
        // 같은 200 status에 SUCCESS와 NO_ACTIVE 두 example이 있지만 identifier로는 병합되므로
        // null 케이스는 문서화하지 않고 body만 검증한다.
        every {
            getActiveAgentChatService(
                DocsFixtures.MEMBER_ID,
                GetActiveAgentChatQuery(AgentChatScope.NOTE, null, DocsFixtures.NOTE_ID),
            )
        } returns null

        mockMvc.perform(
            get("/v1/agent-chats/active")
                .param("scope", "note")
                .param("noteId", DocsFixtures.NOTE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data").value(nullValue()))

        verify(exactly = 1) {
            getActiveAgentChatService(
                DocsFixtures.MEMBER_ID,
                GetActiveAgentChatQuery(AgentChatScope.NOTE, null, DocsFixtures.NOTE_ID),
            )
        }
    }

    @Test
    @WithMockMember
    fun `활성 세션 조회 시 scope와 대상 식별자가 일치하지 않으면 400을 응답한다`() {
        mockMvc.perform(
            get("/v1/agent-chats/active")
                .param("scope", "workspace")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "getActiveAgentChat_BadRequest",
                    resourceDetails = agentChatResource(
                        "활성 세션 조회",
                        "scope와 대상 식별자가 일치하지 않으면 400으로 응답한다 " +
                            "(workspace→workspaceId 필수, note→noteId 필수).",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        queryParameters(*activeQueryParameters().toTypedArray()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { getActiveAgentChatService(any(), any()) }
    }

    @Test
    @WithMockMember
    fun `메시지를 전송하고 SSE로 중계한다`() {
        every { relayAgentChatMessageService.requireOwnedChat(DocsFixtures.MEMBER_ID, chatId) } just Runs
        every { taskExecutor.execute(any()) } answers { firstArg<Runnable>().run() }
        every { heartbeatScheduler.scheduleAtFixedRate(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every {
            relayAgentChatMessageService.relay(DocsFixtures.MEMBER_ID, chatId, "안녕", any(), any())
        } answers {
            val sink = arg<(String, String) -> Unit>(4)
            sink("message_start", """{"chatId":"$chatId","messageId":"m1"}""")
            sink("token", """{"delta":"안"}""")
            sink("message_end", """{"messageId":"m1","content":"안녕하세요"}""")
        }

        val mvcResult = mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content("""{"message":"안녕"}"""),
        )
            .andExpect(request().asyncStarted())
            .andReturn()

        mockMvc.perform(asyncDispatch(mvcResult))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
            // APP-229. 이 헤더가 없으면 nginx가 스트림을 버퍼링해 토큰이 통째로 도착한다.
            .andExpect(header().string("X-Accel-Buffering", "no"))
            // Cache-Control을 직접 세팅하면 Spring Security의 no-store가 지워진다. 살아 있는지 본다.
            .andExpect(header().string("Cache-Control", containsString("no-store")))
            .andExpect(content().string(containsString("event:message_start")))
            .andExpect(content().string(containsString("event:token")))
            .andExpect(content().string(containsString("event:message_end")))
            .andDo(
                document(
                    identifier = "sendAgentChatMessage_Success",
                    resourceDetails = agentChatResource(
                        "메시지 전송 (SSE 중계)",
                        "메시지를 heymoa-ai로 중계하고 SSE(text/event-stream)로 passthrough한다. " +
                            "이벤트 페이로드 계약은 AsyncAPI(asyncapi-web-server.yml) 참고.",
                        "SendAgentChatMessageRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        requestFields(
                            fieldWithPath("message").description("유저 메시지 (공백만으로 구성 불가)")
                                .docsField(
                                    JsonFieldType.STRING,
                                    minLength = 1,
                                    // 공백만(" ", "\t")은 런타임(@NotBlank)에서 거부되므로 계약에도 비공백 패턴을 명시한다.
                                    pattern = "[\\s\\S]*\\S[\\s\\S]*",
                                    example = "안녕",
                                ),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            relayAgentChatMessageService.relay(DocsFixtures.MEMBER_ID, chatId, "안녕", any(), any())
            // 중계 도중 upstream이 조용해도 comment가 나가도록 독립 타이머가 걸려야 한다.
            heartbeatScheduler.scheduleAtFixedRate(any(), any(), any(), any())
        }
    }

    @Test
    @WithMockMember
    fun `없는 채팅에 메시지 전송은 404를 응답한다`() {
        // 소유권 검증은 스트림을 열기 전 동기 단계라, 없는 채팅은 SSE가 아니라 일반 404로 응답한다.
        every { relayAgentChatMessageService.requireOwnedChat(any(), any()) } throws AgentChatNotFoundException()

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                // 스트림 실패는 JSON 오류로 내려온다. SSE 소비자(fetch)는 두 타입을 모두 accept한다.
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                .content("""{"message":"안녕"}"""),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "sendAgentChatMessage_AgentChatNotFoundException",
                    resourceDetails = agentChatResource(
                        "메시지 전송 (SSE 중계)",
                        "존재하지 않거나 소유하지 않은 채팅이면 스트림 시작 전에 404로 응답한다.",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `채팅 히스토리를 조회한다`() {
        every { getAgentChatMessagesService(DocsFixtures.MEMBER_ID, chatId) } returns listOf(
            AgentChatMessageResult(AgentChatMessageRole.USER, "질문", null, Instant.parse("2026-07-22T00:00:00Z")),
            AgentChatMessageResult(AgentChatMessageRole.ASSISTANT, "답변", null, Instant.parse("2026-07-22T00:00:01Z")),
            // 실행 결과 tee — status/url만 있고 decision은 null이다.
            AgentChatMessageResult(
                AgentChatMessageRole.TOOL,
                "Linear APP-123 생성",
                ToolEventResult("linear.create_issue", null, "success", "https://linear.app/heymoa/issue/APP-123"),
                Instant.parse("2026-07-22T00:00:02Z"),
            ),
        )

        mockMvc.perform(get("/v1/agent-chats/{chatId}/messages", chatId).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.messages[0].role").value("USER"))
            .andExpect(jsonPath("$.data.messages[0].toolEvent").value(nullValue()))
            .andExpect(jsonPath("$.data.messages[2].toolEvent.status").value("success"))
            .andDo(
                document(
                    identifier = "getAgentChatMessages_Success",
                    resourceDetails = agentChatResource(
                        "채팅 히스토리 조회",
                        historyDescription,
                        responseSchema = "AgentChatMessagesResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.messages[].role").description("메시지 역할")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "USER",
                                        enumValues = AgentChatMessageRole.entries.map {
                                            it.name
                                        },
                                    ),
                                fieldWithPath("data.messages[].content").description("메시지 내용 (TOOL이면 표시용 요약)")
                                    .docsField(JsonFieldType.STRING, example = "질문"),
                                *toolEventFields("data.messages[]."),
                                instantField("data.messages[].createdAt", "메시지 시각"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `없는 채팅 히스토리 조회는 404를 응답한다`() {
        every { getAgentChatMessagesService(any(), any()) } throws AgentChatNotFoundException()

        mockMvc.perform(get("/v1/agent-chats/{chatId}/messages", chatId).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getAgentChatMessages_AgentChatNotFoundException",
                    resourceDetails = agentChatResource(
                        "채팅 히스토리 조회",
                        historyDescription,
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `도구 실행을 승인한다`() {
        every { resolveToolApprovalService(DocsFixtures.MEMBER_ID, chatId, approvalId, "APPROVED") } just Runs

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/approvals/{approvalId}", chatId, approvalId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"decision":"APPROVED"}"""),
        )
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "resolveToolApproval_Success",
                    resourceDetails = agentChatResource(
                        "도구 승인/거절",
                        "tool_approval_request SSE 이벤트에 대한 응답. 공유·개인 챗봇 공용 (chatId 기준). " +
                            "해당 메시지의 입력자 본인만 호출할 수 있다 — 관전자는 403. " +
                            "승인 시 heymoa-ai의 중단된 도구 실행이 재개되고, 거절 시 도구를 실행하지 않고 " +
                            "스트림이 계속된다 (tool_approval_resolved 이벤트로 결과 전파).",
                        "ResolveToolApprovalRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(*approvalPathParameters().toTypedArray()),
                        requestFields(resolveToolApprovalRequestField()),
                    ),
                ),
            )

        verify(exactly = 1) { resolveToolApprovalService(DocsFixtures.MEMBER_ID, chatId, approvalId, "APPROVED") }
    }

    @Test
    @WithMockMember
    fun `승인 입력자가 아니면 403을 응답한다`() {
        every { resolveToolApprovalService(any(), any(), any(), any()) } throws NotApprovalOwnerException()

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/approvals/{approvalId}", chatId, approvalId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"decision":"APPROVED"}"""),
        )
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("NOT_APPROVAL_OWNER"))
            .andDo(
                document(
                    identifier = "resolveToolApproval_NotApprovalOwnerException",
                    resourceDetails = agentChatResource(
                        "도구 승인/거절",
                        "해당 승인 요청의 입력자 본인이 아니면 403으로 응답한다.",
                        "ResolveToolApprovalRequest",
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*approvalPathParameters().toTypedArray()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `없거나 만료된 승인 요청이면 404를 응답한다`() {
        every { resolveToolApprovalService(any(), any(), any(), any()) } throws ApprovalNotFoundException()

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/approvals/{approvalId}", chatId, approvalId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"decision":"REJECTED"}"""),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("APPROVAL_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "resolveToolApproval_ApprovalNotFoundException",
                    resourceDetails = agentChatResource(
                        "도구 승인/거절",
                        "승인 요청이 없거나 이미 처리·만료됐으면 404로 응답한다.",
                        "ResolveToolApprovalRequest",
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*approvalPathParameters().toTypedArray()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `회의가 끝난 공유 챗봇 승인이면 409를 응답한다`() {
        // 승인은 스트림 밖 요청이라 그 사이 회의가 끝날 수 있다 — 입력 경로(메시지 전송)와 같은 게이트다.
        every { resolveToolApprovalService(any(), any(), any(), any()) } throws MeetingNotActiveException()

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/approvals/{approvalId}", chatId, approvalId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"decision":"APPROVED"}"""),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("MEETING_NOT_ACTIVE"))
            .andDo(
                document(
                    identifier = "resolveToolApproval_MeetingNotActiveException",
                    resourceDetails = agentChatResource(
                        "도구 승인/거절",
                        "공유 챗봇 승인인데 노트 회의가 진행 중이 아니면 409로 응답한다.",
                        "ResolveToolApprovalRequest",
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*approvalPathParameters().toTypedArray()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `decision이 APPROVED나 REJECTED가 아니면 400을 응답한다`() {
        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/approvals/{approvalId}", chatId, approvalId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"decision":"MAYBE"}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "resolveToolApproval_BadRequest",
                    resourceDetails = agentChatResource(
                        "도구 승인/거절",
                        "decision이 APPROVED/REJECTED가 아니면 400으로 응답한다.",
                        "ResolveToolApprovalRequest",
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*approvalPathParameters().toTypedArray()),
                        requestFields(resolveToolApprovalRequestField()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { resolveToolApprovalService(any(), any(), any(), any()) }
    }

    private fun approvalPathParameters() = listOf(
        tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId),
        tsidParameter("approvalId", "승인 요청의 13자 TSID (heymoa-ai 발급)", approvalId),
    )

    private fun resolveToolApprovalRequestField() =
        fieldWithPath("decision").description("승인 결정 (APPROVED: 도구 실행 재개, REJECTED: 도구 미실행)")
            .docsField(
                JsonFieldType.STRING,
                enumValues = listOf("APPROVED", "REJECTED"),
                example = "APPROVED",
            )

    private fun agentChatResource(
        summary: String,
        description: String,
        requestSchema: String? = null,
        responseSchema: String? = null,
    ) = resourceDetails()
        .tag("AgentChat")
        .summary(summary)
        .description(description)
        .apply {
            requestSchema?.let { requestSchema(Schema(it)) }
            responseSchema?.let { responseSchema(Schema(it)) }
        }

    // CreateAgentChatV2Request: scope만 필수, workspaceId/noteId/title은 scope에 따라 조건부라
    // 스키마상으로는 optional·nullable이다(실제 필수 여부는 description·BadRequest example로 표현).
    private fun createAgentChatRequestFields() = listOf(
        fieldWithPath("scope").description("컨텍스트 범위 (workspace: 워크스페이스 전체, note: 노트 단건)")
            .docsField(JsonFieldType.STRING, enumValues = listOf("workspace", "note"), example = "note"),
        fieldWithPath("workspaceId").optional().description("연결할 워크스페이스 TSID (scope=workspace일 때 필수)")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                pattern = DocsFixtures.TSID_PATTERN,
                minLength = 13,
                maxLength = 13,
                example = DocsFixtures.WORKSPACE_ID,
            ),
        fieldWithPath("noteId").optional().description("연결할 노트 TSID (scope=note일 때 필수)")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                pattern = DocsFixtures.TSID_PATTERN,
                minLength = 13,
                maxLength = 13,
                example = DocsFixtures.NOTE_ID,
            ),
        fieldWithPath("title").optional().description("대화 제목 (없으면 기본값, 최대 200자)")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                maxLength = AgentChat.MAX_TITLE_LENGTH,
                example = "회의 후속",
            ),
    )

    // AgentChatV2: chatId·scope·createdAt만 required — workspaceId/noteId는 scope에 따라 하나만 채워진다
    // (다른 하나는 계약상 null). title은 항상 채워지지만 계약 스키마는 optional로 둔다.
    private fun agentChatV2ResponseFields(scopeExample: String, title: String) = listOf(
        tsidField("data.chatId", "채팅 세션의 13자리 TSID", chatId),
        fieldWithPath("data.scope").description("컨텍스트 범위")
            .docsField(JsonFieldType.STRING, enumValues = listOf("workspace", "note"), example = scopeExample),
        fieldWithPath("data.workspaceId").optional()
            .description("연결된 워크스페이스 (scope=note면 null)")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                pattern = DocsFixtures.TSID_PATTERN,
                minLength = 13,
                maxLength = 13,
                // scope에 따라 실제 값은 null일 수 있지만 schema example은 "값이 있을 때의 모양"이다.
                example = DocsFixtures.WORKSPACE_ID,
            ),
        fieldWithPath("data.noteId").optional()
            .description("연결된 노트 (scope=workspace면 null)")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                pattern = DocsFixtures.TSID_PATTERN,
                minLength = 13,
                maxLength = 13,
                example = DocsFixtures.NOTE_ID,
            ),
        fieldWithPath("data.title").optional().description("대화 제목")
            .docsField(JsonFieldType.STRING, nullable = true, example = title),
        instantField("data.createdAt", "생성 시각"),
    )

    private fun activeQueryParameters() = listOf(
        parameterWithName("scope").description("컨텍스트 범위 (workspace: 워크스페이스 전체, note: 노트 단건)")
            .docsParameter(enumValues = listOf("workspace", "note"), example = "workspace"),
        parameterWithName("workspaceId").description("조회할 워크스페이스 TSID (scope=workspace일 때 필수)")
            .docsParameter(
                optional = true,
                pattern = DocsFixtures.TSID_PATTERN,
                minLength = 13,
                maxLength = 13,
                example = DocsFixtures.WORKSPACE_ID,
            ),
        parameterWithName("noteId").description("조회할 노트 TSID (scope=note일 때 필수)")
            .docsParameter(
                optional = true,
                pattern = DocsFixtures.TSID_PATTERN,
                minLength = 13,
                maxLength = 13,
                example = DocsFixtures.NOTE_ID,
            ),
    )
}
