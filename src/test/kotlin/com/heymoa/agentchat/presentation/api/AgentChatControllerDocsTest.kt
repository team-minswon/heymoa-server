package com.heymoa.agentchat.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.agentchat.application.CreateAgentChatService
import com.heymoa.agentchat.application.GetAgentChatMessagesService
import com.heymoa.agentchat.application.RelayAgentChatMessageService
import com.heymoa.agentchat.application.dto.AgentChatMessageResult
import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.ninjasquad.springmockk.MockkBean
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.verify
import org.hamcrest.Matchers.containsString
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
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

@WebMvcTest(AgentChatController::class)
class AgentChatControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var createAgentChatService: CreateAgentChatService

    @MockkBean
    private lateinit var getAgentChatMessagesService: GetAgentChatMessagesService

    @MockkBean
    private lateinit var relayAgentChatMessageService: RelayAgentChatMessageService

    @MockkBean(name = "agentChatSseExecutor")
    private lateinit var taskExecutor: TaskExecutor

    private val chatId = "0K9GVJT2C4Q2A"

    @Test
    @WithMockMember
    fun `채팅 세션을 생성한다`() {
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
                .content("""{"noteId":"${DocsFixtures.NOTE_ID}","title":"회의 후속"}"""),
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.chatId").value(chatId))
            .andDo(
                document(
                    identifier = "createAgentChat_Success",
                    resourceDetails = agentChatResource(
                        "채팅 세션 생성",
                        "agent 채팅 세션을 생성한다.",
                        "CreateAgentChatRequest",
                        "AgentChatResponse",
                    ),
                    snippets = arrayOf(
                        requestFields(
                            // noteId는 생략 가능하며 명시적 null도 허용된다(optional ≠ nullable).
                            fieldWithPath("noteId").optional().description("연결할 노트 TSID (선택, null 허용)")
                                .docsField(
                                    JsonFieldType.STRING,
                                    nullable = true,
                                    pattern = DocsFixtures.TSID_PATTERN,
                                    minLength = 13,
                                    maxLength = 13,
                                    example = DocsFixtures.NOTE_ID,
                                ),
                            fieldWithPath("title").optional().description("대화 제목 (없으면 기본값, 최대 200자)")
                                .docsField(JsonFieldType.STRING, nullable = true, maxLength = 200, example = "회의 후속"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.chatId", "채팅 세션의 13자리 TSID", chatId),
                                fieldWithPath("data.noteId").optional().description("연결된 노트 (없으면 null)")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        contractRequired = true,
                                        example = DocsFixtures.NOTE_ID,
                                    ),
                                fieldWithPath("data.title").description("대화 제목")
                                    .docsField(JsonFieldType.STRING, example = "회의 후속"),
                                instantField("data.createdAt", "생성 시각"),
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
    fun `채팅 생성 시 노트 접근 예외를 구분해 응답한다`() {
        val cases = listOf(
            Triple(NoteNotFoundException(), "NOTE_NOT_FOUND", "NoteNotFoundException"),
            Triple(ProjectNotFoundException(), "PROJECT_NOT_FOUND", "ProjectNotFoundException"),
            Triple(WorkspaceNotFoundException(), "WORKSPACE_NOT_FOUND", "WorkspaceNotFoundException"),
        )

        cases.forEach { (exception, code, suffix) ->
            every { createAgentChatService(any(), any()) } throws exception

            mockMvc.perform(
                post("/v1/agent-chats")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"noteId":"${DocsFixtures.NOTE_ID}","title":"회의 후속"}"""),
            )
                .andExpect(status().isNotFound)
                .andExpect(jsonPath("$.error.code").value(code))
                .andDo(
                    document(
                        identifier = "createAgentChat_$suffix",
                        resourceDetails = agentChatResource(
                            "채팅 세션 생성",
                            "연결할 노트에 접근할 수 없으면 404로 응답한다.",
                            responseSchema = "AppErrorResponse",
                        ),
                        snippets = arrayOf(
                            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                        ),
                    ),
                )
        }
    }

    @Test
    @WithMockMember
    fun `메시지를 전송하고 SSE로 중계한다`() {
        every { relayAgentChatMessageService.requireOwnedChat(DocsFixtures.MEMBER_ID, chatId) } just Runs
        every { taskExecutor.execute(any()) } answers { firstArg<Runnable>().run() }
        every { relayAgentChatMessageService.relay(DocsFixtures.MEMBER_ID, chatId, "안녕", any()) } answers {
            val sink = arg<(String, String) -> Unit>(3)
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
            .andExpect(content().string(containsString("event:message_start")))
            .andExpect(content().string(containsString("event:token")))
            .andExpect(content().string(containsString("event:message_end")))
            .andDo(
                document(
                    identifier = "sendAgentChatMessage_Success",
                    resourceDetails = agentChatResource(
                        "메시지 전송 (SSE 중계)",
                        "메시지를 heymoa-ai로 중계하고 SSE(text/event-stream)로 passthrough한다. " +
                            "이벤트 페이로드 계약은 AsyncAPI(agent-chat.web-server) 참고.",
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

        verify(exactly = 1) { relayAgentChatMessageService.relay(DocsFixtures.MEMBER_ID, chatId, "안녕", any()) }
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
            AgentChatMessageResult(AgentChatMessageRole.USER, "질문", Instant.parse("2026-07-22T00:00:00Z")),
            AgentChatMessageResult(AgentChatMessageRole.ASSISTANT, "답변", Instant.parse("2026-07-22T00:00:01Z")),
        )

        mockMvc.perform(get("/v1/agent-chats/{chatId}/messages", chatId).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.messages[0].role").value("USER"))
            .andDo(
                document(
                    identifier = "getAgentChatMessages_Success",
                    resourceDetails = agentChatResource(
                        "채팅 히스토리 조회",
                        "채팅 세션의 표시용 메시지를 시간순 조회한다.",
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
                                fieldWithPath("data.messages[].content").description("메시지 내용")
                                    .docsField(JsonFieldType.STRING, example = "질문"),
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
                        "채팅 세션의 표시용 메시지를 시간순 조회한다.",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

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
}
