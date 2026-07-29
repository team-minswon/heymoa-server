package com.heymoa.agentchat.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.agentchat.application.GetNoteSharedChatMessagesService
import com.heymoa.agentchat.application.RelayNoteSharedChatMessageService
import com.heymoa.agentchat.application.dto.AcquiredNoteSharedChatLock
import com.heymoa.agentchat.application.dto.NoteSharedChatMessageResult
import com.heymoa.agentchat.application.dto.NoteSharedChatResult
import com.heymoa.agentchat.application.dto.PendingToolApprovalResult
import com.heymoa.agentchat.application.dto.ToolEventResult
import com.heymoa.agentchat.application.exception.ChatLockedException
import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.toolEventFields
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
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
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.concurrent.ScheduledExecutorService

@WebMvcTest(NoteSharedChatController::class)
class NoteSharedChatControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var getNoteSharedChatMessagesService: GetNoteSharedChatMessagesService

    @MockkBean
    private lateinit var relayNoteSharedChatMessageService: RelayNoteSharedChatMessageService

    @MockkBean(name = "agentChatSseExecutor")
    private lateinit var taskExecutor: TaskExecutor

    @MockkBean(name = "agentChatHeartbeatScheduler")
    private lateinit var heartbeatScheduler: ScheduledExecutorService

    private val chatId = "0K9GVJT2C4Q2A"
    private val userMessageId = "0K9GVJT2C4Q3B"
    private val assistantMessageId = "0K9GVJT2C4Q4C"
    private val approvedToolMessageId = "0K9GVJT2C4Q5D"
    private val resultToolMessageId = "0K9GVJT2C4Q6E"
    private val approvalId = "0K9GVJT2C4Q7F"

    // 잠금은 스트림을 열기 전 동기 단계에서 획득하고, 그 결과를 중계 스레드로 넘긴다.
    private val acquiredLock = AcquiredNoteSharedChatLock(
        DocsFixtures.NOTE_ID,
        chatId,
        DocsFixtures.WORKSPACE_ID,
        Instant.parse("2026-07-22T10:20:00Z"),
    )

    @Test
    @WithMockMember
    fun `공유 챗봇 히스토리와 잠금 상태를 조회한다`() {
        every { getNoteSharedChatMessagesService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns
            NoteSharedChatResult(
                chatId = chatId,
                locked = true,
                lockedBy = DocsFixtures.MEMBER_NAME,
                pendingApproval = PendingToolApprovalResult(
                    approvalId = approvalId,
                    tool = "linear.create_issue",
                    summary = "Linear 이슈 생성",
                ),
                messages = listOf(
                    NoteSharedChatMessageResult(
                        userMessageId,
                        NoteSharedChatMessageRole.USER,
                        DocsFixtures.MEMBER_NAME,
                        "방금 논의한 배포 이슈 요약해줘",
                        null,
                        Instant.parse("2026-07-22T10:15:00Z"),
                    ),
                    NoteSharedChatMessageResult(
                        assistantMessageId,
                        NoteSharedChatMessageRole.ASSISTANT,
                        null,
                        "배포 관련 논의 요약입니다...",
                        null,
                        Instant.parse("2026-07-22T10:15:21Z"),
                    ),
                    // 승인 확정 tee — decision만 있고 status/url은 null이다.
                    NoteSharedChatMessageResult(
                        approvedToolMessageId,
                        NoteSharedChatMessageRole.TOOL,
                        null,
                        "${DocsFixtures.MEMBER_NAME}님이 승인 → Linear 이슈 생성",
                        ToolEventResult("linear.create_issue", "APPROVED", null, null),
                        Instant.parse("2026-07-22T10:15:40Z"),
                    ),
                    // 실행 결과 tee — status/url만 있고 decision은 null이다.
                    NoteSharedChatMessageResult(
                        resultToolMessageId,
                        NoteSharedChatMessageRole.TOOL,
                        null,
                        "Linear APP-123 생성",
                        ToolEventResult(
                            "linear.create_issue",
                            null,
                            "success",
                            "https://linear.app/heymoa/issue/APP-123",
                        ),
                        Instant.parse("2026-07-22T10:15:45Z"),
                    ),
                ),
            )

        mockMvc.perform(
            get("/v1/notes/{noteId}/chat/messages", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.chatId").value(chatId))
            .andExpect(jsonPath("$.data.lock.locked").value(true))
            .andExpect(jsonPath("$.data.lock.lockedBy").value(DocsFixtures.MEMBER_NAME))
            .andExpect(jsonPath("$.data.lock.pendingApproval.approvalId").value(approvalId))
            .andExpect(jsonPath("$.data.messages[0].role").value("USER"))
            .andExpect(jsonPath("$.data.messages[0].toolEvent").value(nullValue()))
            .andExpect(jsonPath("$.data.messages[1].authorName").value(nullValue()))
            .andExpect(jsonPath("$.data.messages[2].toolEvent.decision").value("APPROVED"))
            .andExpect(jsonPath("$.data.messages[3].toolEvent.status").value("success"))
            .andDo(
                document(
                    identifier = "getNoteSharedChatMessages_Success",
                    resourceDetails = historyResource("NoteSharedChatResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *historyResponseFields().toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getNoteSharedChatMessagesService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) }
    }

    @Test
    @WithMockMember
    fun `히스토리 조회의 찾을 수 없음 예외를 구분해 응답한다`() {
        notFoundCases().forEach { (exception, code, suffix) ->
            every { getNoteSharedChatMessagesService(any(), any()) } throws exception

            mockMvc.perform(
                get("/v1/notes/{noteId}/chat/messages", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
            )
                .andExpect(status().isNotFound)
                .andExpect(jsonPath("$.error.code").value(code))
                .andDo(
                    document(
                        identifier = "getNoteSharedChatMessages_$suffix",
                        resourceDetails = historyResource("AppErrorResponse"),
                        snippets = arrayOf(
                            pathParameters(noteIdParameter()),
                            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                        ),
                    ),
                )
        }
    }

    @Test
    @WithMockMember
    fun `공유 챗봇에 메시지를 전송하고 SSE로 중계한다`() {
        every {
            relayNoteSharedChatMessageService.acquireLock(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID)
        } returns acquiredLock
        every { taskExecutor.execute(any()) } answers { firstArg<Runnable>().run() }
        every { heartbeatScheduler.scheduleAtFixedRate(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every {
            relayNoteSharedChatMessageService.relay(
                DocsFixtures.MEMBER_ID,
                DocsFixtures.NOTE_ID,
                MESSAGE,
                acquiredLock,
                any(),
                any(),
            )
        } answers {
            val sink = arg<(String, String) -> Unit>(5)
            sink("message_start", """{"chatId":"$chatId","messageId":"$assistantMessageId"}""")
            sink("token", """{"delta":"배포"}""")
            sink("message_end", """{"messageId":"$assistantMessageId","content":"배포 관련 논의 요약입니다..."}""")
        }

        val mvcResult = mockMvc.perform(
            post("/v1/notes/{noteId}/chat/messages", DocsFixtures.NOTE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content("""{"message":"$MESSAGE"}"""),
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
                    identifier = "sendNoteSharedChatMessage_Success",
                    resourceDetails = sendResource(requestSchema = SEND_REQUEST_SCHEMA),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        requestFields(messageField()),
                    ),
                ),
            )

        verify(exactly = 1) {
            relayNoteSharedChatMessageService.relay(
                DocsFixtures.MEMBER_ID,
                DocsFixtures.NOTE_ID,
                MESSAGE,
                acquiredLock,
                any(),
                any(),
            )
            // 중계 도중 upstream이 조용해도 comment가 나가도록 독립 타이머가 걸려야 한다.
            heartbeatScheduler.scheduleAtFixedRate(any(), any(), any(), any())
        }
    }

    @Test
    @WithMockMember
    fun `회의가 진행 중이 아니면 409를 응답한다`() {
        every { relayNoteSharedChatMessageService.acquireLock(any(), any()) } throws MeetingNotActiveException()

        mockMvc.perform(
            post("/v1/notes/{noteId}/chat/messages", DocsFixtures.NOTE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                .content("""{"message":"$MESSAGE"}"""),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("MEETING_NOT_ACTIVE"))
            .andDo(
                document(
                    identifier = "sendNoteSharedChatMessage_MeetingNotActiveException",
                    resourceDetails = sendResource(
                        requestSchema = SEND_REQUEST_SCHEMA,
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) {
            relayNoteSharedChatMessageService.relay(any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    @WithMockMember
    fun `다른 멤버가 입력 중이면 409를 응답한다`() {
        every { relayNoteSharedChatMessageService.acquireLock(any(), any()) } throws ChatLockedException()

        mockMvc.perform(
            post("/v1/notes/{noteId}/chat/messages", DocsFixtures.NOTE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                .content("""{"message":"$MESSAGE"}"""),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("CHAT_LOCKED"))
            .andDo(
                document(
                    identifier = "sendNoteSharedChatMessage_ChatLockedException",
                    resourceDetails = sendResource(
                        requestSchema = SEND_REQUEST_SCHEMA,
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `메시지 전송의 찾을 수 없음 예외를 구분해 응답한다`() {
        // 잠금 획득까지 스트림을 열기 전 동기 단계라, 접근할 수 없는 노트는 SSE가 아니라 일반 404로 응답한다.
        notFoundCases().forEach { (exception, code, suffix) ->
            every { relayNoteSharedChatMessageService.acquireLock(any(), any()) } throws exception

            mockMvc.perform(
                post("/v1/notes/{noteId}/chat/messages", DocsFixtures.NOTE_ID)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                    .content("""{"message":"$MESSAGE"}"""),
            )
                .andExpect(status().isNotFound)
                .andExpect(jsonPath("$.error.code").value(code))
                .andDo(
                    document(
                        identifier = "sendNoteSharedChatMessage_$suffix",
                        resourceDetails = sendResource(
                            requestSchema = SEND_REQUEST_SCHEMA,
                            responseSchema = "AppErrorResponse",
                        ),
                        snippets = arrayOf(
                            pathParameters(noteIdParameter()),
                            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                        ),
                    ),
                )
        }
    }

    @Test
    @WithMockMember
    fun `메시지가 공백이면 400을 응답한다`() {
        mockMvc.perform(
            post("/v1/notes/{noteId}/chat/messages", DocsFixtures.NOTE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                .content("""{"message":"   "}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "sendNoteSharedChatMessage_BadRequest",
                    resourceDetails = sendResource(
                        requestSchema = SEND_REQUEST_SCHEMA,
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        requestFields(messageField()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { relayNoteSharedChatMessageService.acquireLock(any(), any()) }
    }

    // NoteAccessHandler는 노트 유실뿐 아니라 비멤버(WORKSPACE_NOT_FOUND — 존재 은닉)와
    // 프로젝트 유실(PROJECT_NOT_FOUND)에도 404를 던진다. 같은 status의 업무 예외는 각각 문서화한다.
    private fun notFoundCases() = listOf(
        Triple(NoteNotFoundException(), "NOTE_NOT_FOUND", "NoteNotFoundException"),
        Triple(WorkspaceNotFoundException(), "WORKSPACE_NOT_FOUND", "WorkspaceNotFoundException"),
        Triple(ProjectNotFoundException(), "PROJECT_NOT_FOUND", "ProjectNotFoundException"),
    )

    // 같은 operation의 tag·summary·description은 모든 테스트에서 동일해야 최종 계약이 결정적이다.
    private fun historyResource(responseSchema: String) = noteSharedChatResource(
        summary = "공유 챗봇 히스토리 + 잠금 상태 조회",
        description = "노트 공유 챗봇의 메시지를 시간순 조회한다. 노트 멤버 전원이 조회할 수 있고, " +
            "챗이 아직 없으면 조회 시점에 생성한다(chatId는 항상 존재). 잠금 상태(현재 입력 중인 멤버)와 " +
            "승인 대기 상태(pendingApproval)를 함께 반환하며 관전자 표시용 폴링 대상이다. " +
            "접근할 수 없는 노트면 404다.",
        responseSchema = responseSchema,
    )

    private fun sendResource(requestSchema: String? = null, responseSchema: String? = null) = noteSharedChatResource(
        summary = "공유 챗봇 메시지 전송 (SSE 중계)",
        description = "공유 챗봇에 메시지를 보내고 응답을 SSE(text/event-stream)로 passthrough한다. " +
            "이벤트 페이로드 계약은 AsyncAPI(asyncapi-web-server.yml) 참고. 게이트는 스트림을 열기 전에 " +
            "동기 검증한다 — 접근할 수 없는 노트면 404, 회의 상태가 IN_PROGRESS가 아니면 " +
            "409(MEETING_NOT_ACTIVE; NOT_STARTED·PAUSED·ENDED), 다른 멤버가 입력 중이면 409(CHAT_LOCKED). 입력 잠금은 " +
            "요청 시작에 획득하고 스트림 종료 시 해제하며 TTL은 300초다.",
        requestSchema = requestSchema,
        responseSchema = responseSchema,
    )

    private fun noteSharedChatResource(
        summary: String,
        description: String,
        requestSchema: String? = null,
        responseSchema: String? = null,
    ) = resourceDetails()
        .tag("NoteSharedChat")
        .summary(summary)
        .description(description)
        .apply {
            requestSchema?.let { requestSchema(Schema(it)) }
            responseSchema?.let { responseSchema(Schema(it)) }
        }

    private fun noteIdParameter() = tsidParameter("noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID)

    private fun messageField() = fieldWithPath("message").description("유저 메시지 (공백만으로 구성 불가)")
        .docsField(
            JsonFieldType.STRING,
            minLength = 1,
            // 공백만(" ", "\t")은 런타임(@NotBlank)에서 거부되므로 계약에도 비공백 패턴을 명시한다.
            pattern = "[\\s\\S]*\\S[\\s\\S]*",
            example = MESSAGE,
        )

    private fun historyResponseFields() = listOf(
        tsidField("data.chatId", "공유 챗봇 세션의 13자리 TSID (승인 API 등에서 사용)", chatId),
        fieldWithPath("data.lock").description("입력 잠금 상태").docsField(JsonFieldType.OBJECT),
        fieldWithPath("data.lock.locked").description("현재 다른 멤버가 입력 중인지 여부 (만료된 잠금은 false)")
            .docsField(JsonFieldType.BOOLEAN, example = true),
        fieldWithPath("data.lock.lockedBy").description("입력 중인 멤버 표시 이름 (잠금이 없으면 null)")
            .docsField(JsonFieldType.STRING, nullable = true, example = DocsFixtures.MEMBER_NAME),
        fieldWithPath("data.lock.pendingApproval")
            .description("승인 대기 중이면 관전자 표시용 정보 (대기가 없으면 null) — 관전자 폴링 대상")
            .docsField(JsonFieldType.OBJECT, nullable = true),
        tsidField(
            "data.lock.pendingApproval.approvalId",
            "승인 요청의 13자 TSID (heymoa-ai 발급) — 승인 API 경로에 사용",
            approvalId,
        ),
        fieldWithPath("data.lock.pendingApproval.tool").description("승인 대기 중인 도구 이름")
            .docsField(JsonFieldType.STRING, example = "linear.create_issue"),
        fieldWithPath("data.lock.pendingApproval.summary").optional()
            .description("도구 실행 요약 (AI가 제공하지 않으면 null)")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                example = "Linear 이슈 생성",
            ),
        fieldWithPath("data.messages").description("표시용 메시지 목록 (시간순, 없으면 빈 배열)")
            .docsField(JsonFieldType.ARRAY),
        tsidField("data.messages[].messageId", "메시지의 13자리 TSID", userMessageId),
        fieldWithPath("data.messages[].role").description("메시지 역할")
            .docsField(
                JsonFieldType.STRING,
                example = "USER",
                enumValues = NoteSharedChatMessageRole.entries.map { it.name },
            ),
        // ASSISTANT 항목에서만 null이라 restdocs 검증상 optional이어야 하지만, 키는 항상 존재하므로
        // nullable≠optional 규칙대로 계약은 required다.
        fieldWithPath("data.messages[].authorName").optional()
            .description("USER 메시지의 작성자 표시 이름 (ASSISTANT/TOOL은 null)")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                example = DocsFixtures.MEMBER_NAME,
            ),
        fieldWithPath("data.messages[].content").description("메시지 내용 (TOOL이면 표시용 요약)")
            .docsField(JsonFieldType.STRING, example = "방금 논의한 배포 이슈 요약해줘"),
        *toolEventFields("data.messages[]."),
        instantField("data.messages[].createdAt", "메시지 시각"),
    )

    companion object {
        // requestSchema 이름은 body를 보내는 모든 테스트에 붙여야 한다 — generator가 resource 목록의
        // 첫 항목 이름만 쓰므로 하나라도 빠지면 자동 생성 이름으로 밀린다.
        private const val SEND_REQUEST_SCHEMA = "SendNoteSharedChatMessageRequest"
        private const val MESSAGE = "방금 논의한 배포 이슈 요약해줘"
    }
}
