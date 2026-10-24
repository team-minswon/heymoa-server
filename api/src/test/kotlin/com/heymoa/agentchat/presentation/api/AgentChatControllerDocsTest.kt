package com.heymoa.agentchat.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.agentchat.application.CancelAgentChatTurnService
import com.heymoa.agentchat.application.CreateAgentChatService
import com.heymoa.agentchat.application.DeleteAgentChatService
import com.heymoa.agentchat.application.GetAgentChatMessagesService
import com.heymoa.agentchat.application.GetAgentChatsService
import com.heymoa.agentchat.application.RenameAgentChatService
import com.heymoa.agentchat.application.ResolveToolApprovalService
import com.heymoa.agentchat.application.SendAgentChatMessageService
import com.heymoa.agentchat.application.dto.AgentChatHistoryResult
import com.heymoa.agentchat.application.dto.AgentChatListCursor
import com.heymoa.agentchat.application.dto.AgentChatListPage
import com.heymoa.agentchat.application.dto.AgentChatMessageResult
import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.AgentChatSummary
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.application.dto.RunningTurn
import com.heymoa.agentchat.application.dto.ToolEventResult
import com.heymoa.agentchat.application.exception.AgentChatBusyException
import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.application.exception.ScopeOutOfWorkspaceException
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ApprovalCard
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.presentation.api.dto.SendAgentChatMessageRequest
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.approvalCardFields
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.toolEventFields
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.restdocs.headers.HeaderDocumentation.headerWithName
import org.springframework.restdocs.headers.HeaderDocumentation.responseHeaders
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class AgentChatControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var createAgentChatService: CreateAgentChatService

    @Autowired
    private lateinit var getAgentChatMessagesService: GetAgentChatMessagesService

    @Autowired
    private lateinit var getAgentChatsService: GetAgentChatsService

    @Autowired
    private lateinit var sendAgentChatMessageService: SendAgentChatMessageService

    @Autowired
    private lateinit var resolveToolApprovalService: ResolveToolApprovalService

    @Autowired
    private lateinit var cancelAgentChatTurnService: CancelAgentChatTurnService

    @Autowired
    private lateinit var deleteAgentChatService: DeleteAgentChatService

    @Autowired
    private lateinit var renameAgentChatService: RenameAgentChatService

    private val chatId = "0K9GVJT2C4Q2A"
    private val turnId = "0K9GVJT2C4Q3B"
    private val approvalId = "0K9GVJT2C4Q7F"

    /** 턴 하나의 필드. `activeTurn`·`lastTurn` 이 같은 모양이라 한 곳에서 만든다. */
    private fun turnFields(prefix: String, description: String) = arrayOf(
        // **키는 언제나 나가고 값만 null 이다.** `.optional()` 만 두면 생성 계약에서 키 자체가 생략 가능해진다.
        fieldWithPath(prefix).description(description).optional()
            .docsField(JsonFieldType.OBJECT, nullable = true, contractRequired = true),
        tsidField("$prefix.turnId", "턴의 13자리 TSID", turnId),
        fieldWithPath("$prefix.status").description("턴 상태")
            .docsField(
                JsonFieldType.STRING,
                example = "FAILED",
                enumValues = AgentChatTurnStatus.entries.map {
                    it.name
                },
            ),
        fieldWithPath("$prefix.failureCode").description("FAILED 일 때만 채워진다")
            .optional()
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                example = "UPSTREAM_ERROR",
                enumValues = TurnFailureCode.entries.map { it.name },
                contractRequired = true,
            ),
        fieldWithPath("$prefix.pendingApproval").description(
            "돌아온 화면이 다시 그릴 승인 카드. **status 가 WAITING_APPROVAL 일 때만 있다** — " +
                "상태로 안 가르면 중지된 옛 턴의 카드가 새 턴 위에 「눌러도 404」로 뜬다. " +
                "**expiresAt 이 없다**: 만료를 안 두므로 필드를 남기면 화면이 없는 시계를 그린다",
        ).optional().docsField(JsonFieldType.OBJECT, nullable = true, contractRequired = true),
        tsidField("$prefix.pendingApproval.approvalId", "승인 요청의 13자리 TSID", approvalId),
        fieldWithPath("$prefix.pendingApproval.tool").description("승인을 기다리는 도구 이름")
            .optional().docsField(JsonFieldType.STRING, contractRequired = true, example = "linear.create_issue"),
        fieldWithPath("$prefix.pendingApproval.summary").description("카드에 띄울 한 줄 요약")
            .optional()
            .docsField(JsonFieldType.STRING, nullable = true, contractRequired = true, example = "Linear 이슈를 만듭니다"),
        fieldWithPath("$prefix.pendingApproval.args").description(
            "도구 인자. **서버가 해석하지 않은 값 그대로**이고 도구마다 모양이 다르다. " +
                "인자 없는 도구와 옛 행은 null 이고 그때 카드는 요약만으로 묻는다",
        ).optional().docsField(
            JsonFieldType.STRING,
            nullable = true,
            contractRequired = true,
            example = "{\"title\":\"배포 게이트\"}",
        ),
        *approvalCardFields(
            "$prefix.pendingApproval.card",
            "사람이 읽는 카드 내용. ai 가 안 보냈거나 모양이 계약 밖이었거나 옛 행이면 null 이고, 그때 카드는 요약만으로 묻는다",
        ),
        fieldWithPath("$prefix.retryable").description(
            "지금 다시 눌러도 되나. **저장된 값이 아니라 현재 정책에서 파생한다** — 정책이 바뀌면 옛 행의 배너도 같이 바뀐다",
        ).docsField(JsonFieldType.BOOLEAN, example = "true"),
    )

    /** 실패로 굳은 턴. 엔티티에 전이 메서드가 없어서(불변식이 SQL 에 산다) 목으로 만든다. */
    private fun failedTurn(): AgentChatTurn = mockk<AgentChatTurn>().also {
        every { it.id } returns turnId
        every { it.status } returns AgentChatTurnStatus.FAILED
        every { it.failureCode } returns TurnFailureCode.UPSTREAM_ERROR
    }

    // 같은 operation의 모든 테스트에서 동일해야 한다.
    private val createChatDescription =
        "워크스페이스 아래에 대화를 하나 만든다. 제목을 생략하면 기본값(\"새 대화\")으로 만든다. " +
            "**범위(어느 회의록·프로젝트를 볼지)는 대화가 아니라 메시지마다 붙는다.** " +
            "호출자가 워크스페이스의 멤버가 아니면 존재 여부를 은닉하기 위해 404로 응답한다."

    private val sendMessageDescription =
        "질문을 접수하고 **202 로 턴 id 를 돌려준다.** 프레임은 이 응답으로 오지 않는다 — " +
            "GET /v1/agent-chats/{chatId}/turns/{turnId}/events 로 붙어 받는다 (이벤트 계약은 asyncapi-web-server.yml). " +
            "heymoa-ai 호출이 실패해도 202 다: 턴은 FAILED 로 굳고 스트림의 첫 프레임이 turn_failed 다. " +
            "검증은 접수 전에 끝난다 — 없거나 소유하지 않은 채팅은 404, 범위 상한(20) 초과·잘못된 TSID·워크스페이스 밖 id는 400. " +
            "409는 실패가 아니라 재진입 신호다: 이미 도는 턴이 있으면 details[0] 의 activeTurnId 로 그 턴을 이어받는다. " +
            "**몰리면 접수 전에 거절한다** — heymoa-ai 에 자리가 없거나 내려가는 중이면 503 AGENT_CHAT_AI_BUSY. " +
            "턴 행을 남기지 않고 Retry-After(초) 뒤 같은 질문을 다시 보내면 된다."

    private val cancelTurnDescription =
        "도는 턴을 세운다. **멱등이다** — 이미 끝난 턴에 눌러도 204다. " +
            "그때까지 흘린 token 을 이어 붙인 부분 답이 히스토리에 남고, 붙어 있던 스트림은 turn_cancelled 로 닫힌다. " +
            "소유권 판정이 턴 판정보다 먼저라 없거나 소유하지 않은 대화는 404로 끝나 남의 턴 존재가 새지 않고, " +
            "그 대화에 그 턴이 없으면 **대화 없음(AGENT_CHAT_NOT_FOUND)으로 접지 않은** 별도 404다."

    private val deleteDescription =
        "내 대화를 지운다. 메시지·턴·승인이 함께 사라지고 heymoa-ai 의 대화 기억도 지운다(CHAT_DELETED). " +
            "답이 도는 중이어도 지운다 — 그 턴은 멈추고 붙어 있던 스트림은 더 이어지지 않는다. " +
            "없거나 소유하지 않은 대화는 404 AGENT_CHAT_NOT_FOUND 다 — 이미 지운 대화를 다시 지워도 404 다."

    private val renameDescription =
        "내 대화의 이름을 바꾼다. 한 줄로 접고 양끝 공백을 걷은 뒤 1~100자이고 빈 값·초과는 400 BAD_REQUEST 다(길이는 새 값에만 본다). " +
            "**바꾼 뒤로는 첫 질문·AI 제목이 덮지 않는다**(titleSource USER). 같은 이름이면 아무것도 안 바꾸고 200 이다. " +
            "목록 정렬 시각(updatedAt)은 안 바뀐다. 바뀌면 사용자 이벤트 스트림에 chats.changed 가 나간다. " +
            "없거나 소유하지 않은 대화는 404 AGENT_CHAT_NOT_FOUND 다."

    private val historyDescription =
        "채팅 세션의 표시용 메시지를 시간순 조회한다. TOOL 메시지는 승인/도구 실행 기록(toolEvent)을 포함한다. " +
            "**도는 턴이 있으면 아직 안 굳은 구간도 행으로 실어 준다** — 밀린 것을 한 덩어리로 받는 자리다. " +
            "cursor 는 그 구간의 끝이고, 스트림은 그 뒤 새 것만 준다."

    private val approvalDescription =
        "승인 카드에 대한 응답. **202 로 턴 id 를 돌려준다** — 답의 나머지 절반은 같은 턴의 스트림으로 온다. " +
            "GET /messages 의 cursor 를 after 로 넣어 다시 붙는다 — 승인 대기 중이면 그 값이 카드의 entryId 다. " +
            "본문은 decision 한 필드뿐이고 질문과 범위는 그 턴의 USER 행에서 다시 읽는다. " +
            "그 승인을 부른 본인만 호출할 수 있다 — 아니면 403. " +
            "승인 요청이 없거나 이미 처리됐거나 heymoa-ai 가 멈춰 선 자리가 그 승인이 아니면 404, " +
            "decision 이 APPROVED/REJECTED 가 아니면 400이다. " +
            "몰리면 전송과 같이 접수 전에 거절하고 승인은 다시 누를 수 있게 되돌린다 — " +
            "503 AGENT_CHAT_AI_BUSY, Retry-After(초)."

    private val chatsDescription =
        "그 워크스페이스의 **내** 대화 목록. updatedAt 내림차순 최근 50개이고, 첫 번째가 마지막으로 쓴 대화다. " +
            "**대화는 개인 것이라** 같은 워크스페이스의 남의 대화는 안 나온다. " +
            "runningTurn 은 살아 있는 턴이고 없으면 null 이다 — **본문도 대기 중인 승인도 안 나른다.**"

    @Test
    @WithMockMember
    fun `채팅 세션을 생성한다`() {
        every {
            createAgentChatService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID, CreateAgentChatCommand("질문"))
        } returns AgentChatResult(
            chatId,
            DocsFixtures.WORKSPACE_ID,
            "질문",
            AgentChatTitleSource.USER,
            Instant.parse("2026-07-22T00:00:00Z"),
        )

        mockMvc.perform(
            post("/v1/workspaces/{workspaceId}/agent-chats", DocsFixtures.WORKSPACE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"title":"질문"}"""),
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.workspaceId").value(DocsFixtures.WORKSPACE_ID))
            .andDo(
                document(
                    identifier = "createAgentChat_Success",
                    resourceDetails = agentChatResource(
                        "채팅 세션 생성",
                        createChatDescription,
                        "CreateAgentChatRequest",
                        "AgentChatResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID),
                        ),
                        requestFields(
                            fieldWithPath("title").description("대화 제목 (생략하면 \"새 대화\")")
                                .optional()
                                .docsField(JsonFieldType.STRING, maxLength = 200, example = "질문"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.chatId", "채팅 세션의 13자리 TSID", chatId),
                                tsidField("data.workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID),
                                fieldWithPath("data.title").description("대화 제목")
                                    .docsField(JsonFieldType.STRING, example = "질문"),
                                titleSourceField("data.titleSource", "USER"),
                                instantField("data.createdAt", "생성 시각"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            createAgentChatService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID, CreateAgentChatCommand("질문"))
        }
    }

    @Test
    @WithMockMember
    fun `채팅 생성 시 호출자가 워크스페이스 멤버가 아니면 404를 응답한다`() {
        every { createAgentChatService(any(), any(), any()) } throws WorkspaceNotFoundException()

        mockMvc.perform(
            post("/v1/workspaces/{workspaceId}/agent-chats", DocsFixtures.WORKSPACE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"title":"질문"}"""),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "createAgentChat_WorkspaceNotFoundException",
                    resourceDetails = agentChatResource(
                        "채팅 세션 생성",
                        createChatDescription,
                        "CreateAgentChatRequest",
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
    fun `질문을 접수하고 202 로 턴 id 를 준다`() {
        every {
            sendAgentChatMessageService(DocsFixtures.MEMBER_ID, chatId, "안녕", listOf(DocsFixtures.NOTE_ID), emptyList())
        } returns turnId

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"message":"안녕","noteIds":["${DocsFixtures.NOTE_ID}"]}"""),
        )
            .andExpect(status().isAccepted)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.turnId").value(turnId))
            .andDo(
                document(
                    identifier = "sendAgentChatMessage_Success",
                    resourceDetails = agentChatResource(
                        "메시지 전송 (턴 접수)",
                        sendMessageDescription,
                        "SendAgentChatMessageRequest",
                        "AgentChatTurnStartedResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        requestFields(
                            fieldWithPath("message").description(
                                "유저 메시지 (공백만으로 구성 불가). 범위를 가리키는 자리는 " +
                                    "@[제목](noteId:…) 마커로 실리지만 **스키마가 강제하지 않는다** — " +
                                    "마커 없는 문장도 유효하다.",
                            ).docsField(
                                JsonFieldType.STRING,
                                minLength = 1,
                                pattern = "[\\s\\S]*\\S[\\s\\S]*",
                                example = "안녕",
                            ),
                            fieldWithPath("noteIds").description("이 턴에 볼 회의록. 기본은 빈 배열").optional().docsField(
                                JsonFieldType.ARRAY,
                                maxItems = SendAgentChatMessageRequest.MAX_SCOPE_ITEMS,
                                itemType = "string",
                                itemPattern = DocsFixtures.TSID_PATTERN,
                                itemExample = DocsFixtures.NOTE_ID,
                            ),
                            fieldWithPath("projectIds").description("이 턴에 볼 프로젝트. 기본은 빈 배열").optional().docsField(
                                JsonFieldType.ARRAY,
                                maxItems = SendAgentChatMessageRequest.MAX_SCOPE_ITEMS,
                                itemType = "string",
                                itemPattern = DocsFixtures.TSID_PATTERN,
                                itemExample = DocsFixtures.PROJECT_ID,
                            ),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField(
                                    "data.turnId",
                                    "접수된 턴의 13자리 TSID. 스트림 경로와 중지 경로가 이 값을 쓴다",
                                    turnId,
                                ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            sendAgentChatMessageService(DocsFixtures.MEMBER_ID, chatId, "안녕", listOf(DocsFixtures.NOTE_ID), emptyList())
        }
    }

    @Test
    @WithMockMember
    fun `없는 채팅에 메시지 전송은 404를 응답한다`() {
        every { sendAgentChatMessageService(any(), any(), any(), any(), any()) } throws AgentChatNotFoundException()

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"message":"안녕"}"""),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "sendAgentChatMessage_AgentChatNotFoundException",
                    resourceDetails = agentChatResource(
                        "메시지 전송 (턴 접수)",
                        sendMessageDescription,
                        requestSchema = "SendAgentChatMessageRequest",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    /**
     * 범위 상한(20)과 null 원소는 **타입으로 못 막는 자리**라 검증이 본다. 항목의 모양은 안 본다 —
     * 없는 노트·프로젝트는 접수 뒤 조회가 거른다.
     */
    @Test
    @WithMockMember
    fun `범위 상한을 넘거나 항목이 null 이면 접수 전에 400이다`() {
        val tooMany = (1..21).joinToString(",") { """"${DocsFixtures.NOTE_ID}"""" }
        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"message":"안녕","noteIds":[$tooMany]}"""),
        )
            .andExpect(status().isBadRequest)
            .andDo(
                document(
                    identifier = "sendAgentChatMessage_BadRequest",
                    resourceDetails = agentChatResource(
                        "메시지 전송 (턴 접수)",
                        sendMessageDescription,
                        requestSchema = "SendAgentChatMessageRequest",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        // Jackson 의 코틀린 모듈은 `List<String>` 안의 null 원소를 통과시킨다 — 검증 코드까지 흘러가면 500 이 된다.
        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"message":"안녕","noteIds":[null]}"""),
        )
            .andExpect(status().isBadRequest)

        verify(exactly = 0) { sendAgentChatMessageService(any(), any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `범위가 워크스페이스 밖이면 접수 전에 400이다`() {
        every { sendAgentChatMessageService(any(), any(), any(), any(), any()) } throws
            ScopeOutOfWorkspaceException("이 워크스페이스에 없는 회의록이 포함됐습니다.")

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"message":"안녕","noteIds":["${DocsFixtures.NOTE_ID}"]}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("SCOPE_OUT_OF_WORKSPACE"))
            // 어느 id가 밖이었는지는 안 싣는다 — 갈라 답하면 남의 워크스페이스 존재가 샌다.
            .andExpect(jsonPath("$.error.message").value(not(containsString(DocsFixtures.NOTE_ID))))
            .andDo(
                document(
                    identifier = "sendAgentChatMessage_ScopeOutOfWorkspaceException",
                    resourceDetails = agentChatResource(
                        "메시지 전송 (턴 접수)",
                        sendMessageDescription,
                        requestSchema = "SendAgentChatMessageRequest",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    /** **409는 실패가 아니라 재진입 신호다.** `activeTurnId` 가 계약에 없으면 화면이 그 구분을 못 한다. */
    @Test
    @WithMockMember
    fun `도는 중에 또 보내면 409 이고 도는 턴의 id 가 실린다`() {
        every { sendAgentChatMessageService(any(), any(), any(), any(), any()) } throws
            AgentChatTurnInProgressException(turnId)

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"message":"안녕"}"""),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_TURN_IN_PROGRESS"))
            .andExpect(jsonPath("$.error.details[0].field").value("activeTurnId"))
            .andExpect(jsonPath("$.error.details[0].message").value(turnId))
            .andDo(
                document(
                    identifier = "sendAgentChatMessage_AgentChatTurnInProgressException",
                    resourceDetails = agentChatResource(
                        "메시지 전송 (턴 접수)",
                        sendMessageDescription,
                        requestSchema = "SendAgentChatMessageRequest",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    /** 몰림의 두 거절. 턴 행이 안 남고 `Retry-After` 가 실린다 — 화면은 입력을 되살리고 그 뒤에 다시 보낸다. */
    @Test
    @WithMockMember
    fun `ai 에 자리가 없으면 접수 전에 503 이고 다시 보낼 시각이 실린다`() {
        every { sendAgentChatMessageService(any(), any(), any(), any(), any()) } throws AgentChatBusyException(10)

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"message":"안녕"}"""),
        )
            .andExpect(status().isServiceUnavailable)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_AI_BUSY"))
            .andExpect(header().string(HttpHeaders.RETRY_AFTER, "10"))
            .andDo(
                document(
                    identifier = "sendAgentChatMessage_AgentChatBusyException",
                    resourceDetails = agentChatResource(
                        "메시지 전송 (턴 접수)",
                        sendMessageDescription,
                        requestSchema = "SendAgentChatMessageRequest",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        responseHeaders(headerWithName(HttpHeaders.RETRY_AFTER).description("다시 보내도 되는 때까지 초")),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `도는 턴을 중지한다`() {
        every { cancelAgentChatTurnService(DocsFixtures.MEMBER_ID, chatId, turnId) } just Runs

        mockMvc.perform(post("/v1/agent-chats/{chatId}/turns/{turnId}/cancel", chatId, turnId))
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "cancelAgentChatTurn_Success",
                    resourceDetails = agentChatResource("턴 중지", cancelTurnDescription),
                    snippets = arrayOf(pathParameters(*turnPathParameters().toTypedArray())),
                ),
            )

        verify(exactly = 1) { cancelAgentChatTurnService(DocsFixtures.MEMBER_ID, chatId, turnId) }
    }

    @Test
    @WithMockMember
    fun `내 대화를 지운다`() {
        every { deleteAgentChatService(DocsFixtures.MEMBER_ID, chatId) } just Runs

        mockMvc.perform(delete("/v1/agent-chats/{chatId}", chatId))
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "deleteAgentChat_Success",
                    resourceDetails = agentChatResource("대화 삭제", deleteDescription),
                    snippets = arrayOf(pathParameters(tsidParameter("chatId", "지울 채팅 세션의 13자리 TSID", chatId))),
                ),
            )

        verify(exactly = 1) { deleteAgentChatService(DocsFixtures.MEMBER_ID, chatId) }
    }

    @Test
    @WithMockMember
    fun `없거나 남의 대화를 지우면 404 다`() {
        every { deleteAgentChatService(any(), any()) } throws AgentChatNotFoundException()

        mockMvc.perform(delete("/v1/agent-chats/{chatId}", chatId))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "deleteAgentChat_AgentChatNotFoundException",
                    resourceDetails = agentChatResource(
                        "대화 삭제",
                        deleteDescription,
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "지울 채팅 세션의 13자리 TSID", chatId)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `내 대화의 이름을 바꾼다`() {
        every { renameAgentChatService(DocsFixtures.MEMBER_ID, chatId, "배포 게이트 정리") } returns renamed("배포 게이트 정리")

        mockMvc.perform(
            patch("/v1/agent-chats/{chatId}", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"title":"배포 게이트 정리"}"""),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.title").value("배포 게이트 정리"))
            .andExpect(jsonPath("$.data.titleSource").value("USER"))
            .andDo(
                document(
                    identifier = "renameAgentChat_Success",
                    resourceDetails = agentChatResource(
                        "대화 이름 변경",
                        renameDescription,
                        "RenameAgentChatRequest",
                        "AgentChatResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        requestFields(
                            fieldWithPath("title").description("새 이름. 한 줄로 접고 양끝 공백을 걷은 뒤 1~100자")
                                .docsField(JsonFieldType.STRING, maxLength = 100, example = "배포 게이트 정리"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.chatId", "채팅 세션의 13자리 TSID", chatId),
                                tsidField("data.workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID),
                                fieldWithPath("data.title").description("대화 제목")
                                    .docsField(JsonFieldType.STRING, example = "배포 게이트 정리"),
                                titleSourceField("data.titleSource", "USER"),
                                instantField("data.createdAt", "생성 시각"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `빈 이름은 400 이다`() {
        mockMvc.perform(
            patch("/v1/agent-chats/{chatId}", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"title":"   "}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "renameAgentChat_BadRequest",
                    resourceDetails = agentChatResource(
                        "대화 이름 변경",
                        renameDescription,
                        "RenameAgentChatRequest",
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
                ),
            )

        verify(exactly = 0) { renameAgentChatService(any(), any(), any()) }
    }

    /** 길이는 양끝 공백을 걷고 잰다 — 100자는 통과하고 101자는 400 이다. */
    @Test
    @WithMockMember
    fun `100자를 넘는 이름은 400 이다`() {
        every { renameAgentChatService(any(), any(), any()) } returns renamed("가".repeat(100))

        mockMvc.perform(
            patch("/v1/agent-chats/{chatId}", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"title":"${"가".repeat(101)}"}"""),
        ).andExpect(status().isBadRequest)
        mockMvc.perform(
            patch("/v1/agent-chats/{chatId}", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"title":" ${"가".repeat(100)} "}"""),
        ).andExpect(status().isOk)

        verify(exactly = 1) { renameAgentChatService(any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `없거나 남의 대화의 이름을 바꾸면 404 다`() {
        every { renameAgentChatService(any(), any(), any()) } throws AgentChatNotFoundException()

        mockMvc.perform(
            patch("/v1/agent-chats/{chatId}", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"title":"새 이름"}"""),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "renameAgentChat_AgentChatNotFoundException",
                    resourceDetails = agentChatResource(
                        "대화 이름 변경",
                        renameDescription,
                        "RenameAgentChatRequest",
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun renamed(title: String) = AgentChatResult(
        chatId,
        DocsFixtures.WORKSPACE_ID,
        title,
        AgentChatTitleSource.USER,
        Instant.parse("2026-07-22T00:00:00Z"),
    )

    /** 같은 path·method·status 의 업무 예외를 생략하지 않는다 — 둘 다 404지만 코드가 다르다. */
    @Test
    @WithMockMember
    fun `남의 대화의 턴을 중지하면 대화 없음 404 다`() {
        every { cancelAgentChatTurnService(any(), any(), any()) } throws AgentChatNotFoundException()

        mockMvc.perform(post("/v1/agent-chats/{chatId}/turns/{turnId}/cancel", chatId, turnId))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "cancelAgentChatTurn_AgentChatNotFoundException",
                    resourceDetails = agentChatResource(
                        "턴 중지",
                        cancelTurnDescription,
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*turnPathParameters().toTypedArray()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `그 대화에 없는 턴을 중지하면 404 이고 대화 없음과 코드가 다르다`() {
        every { cancelAgentChatTurnService(any(), any(), any()) } throws AgentChatTurnNotFoundException()

        mockMvc.perform(post("/v1/agent-chats/{chatId}/turns/{turnId}/cancel", chatId, turnId))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_TURN_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "cancelAgentChatTurn_AgentChatTurnNotFoundException",
                    resourceDetails = agentChatResource(
                        "턴 중지",
                        cancelTurnDescription,
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*turnPathParameters().toTypedArray()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `채팅 히스토리를 조회한다`() {
        val messages = listOf(
            AgentChatMessageResult(
                turnId,
                AgentChatMessageRole.USER,
                "질문",
                listOf(ScopeRef(ScopeRefKind.NOTE, DocsFixtures.NOTE_ID, "주간 배포 회의")),
                null,
                Instant.parse("2026-07-22T00:00:00Z"),
            ),
            AgentChatMessageResult(
                turnId,
                AgentChatMessageRole.THINKING,
                "전사에서 관련 발화를 찾습니다.",
                emptyList(),
                null,
                Instant.parse("2026-07-22T00:00:00.500Z"),
            ),
            // 지워졌거나 권한을 잃은 항목은 title이 null이다 — 둘을 갈라 말하지 않는다.
            AgentChatMessageResult(
                turnId,
                AgentChatMessageRole.ASSISTANT,
                "답변",
                listOf(ScopeRef(ScopeRefKind.PROJECT, "0HZX2K7M9Q4AG", null)),
                null,
                Instant.parse("2026-07-22T00:00:01Z"),
            ),
            AgentChatMessageResult(
                turnId,
                AgentChatMessageRole.TOOL,
                "Linear APP-123 생성",
                emptyList(),
                ToolEventResult("linear.create_issue", null, "success", "https://linear.app/heymoa/issue/APP-123"),
                Instant.parse("2026-07-22T00:00:02Z"),
            ),
            // 확정된 승인 기록은 그 카드를 든다 — 새로고침 뒤에도 승인·거절된 카드를 다시 그린다.
            AgentChatMessageResult(
                turnId,
                AgentChatMessageRole.TOOL,
                "테스트님이 승인 → Linear 이슈 생성",
                emptyList(),
                ToolEventResult(
                    "linear.create_issue",
                    "APPROVED",
                    null,
                    null,
                    ApprovalCard(
                        title = "Linear 이슈를 만들까요?",
                        target = "HeyMoa 팀",
                        fields = listOf(
                            ApprovalCard.Field("제목", before = "옛 제목", after = "새 제목"),
                            ApprovalCard.Field(
                                "라벨",
                                added = listOf("버그"),
                                removed = listOf("기능"),
                                kept = listOf("server"),
                            ),
                        ),
                        body = ApprovalCard.Body("설명", "배포 전 확인 사항"),
                        items = listOf(
                            ApprovalCard.Item("APP-123", "HeyMoa 팀", listOf(ApprovalCard.Field("상태", "진행 중"))),
                        ),
                    ),
                ),
                Instant.parse("2026-07-22T00:00:01.500Z"),
            ),
        )
        // 도는 턴이 없고 앞 답이 실패로 끝난 상태. 화면이 「다시 시도」 배너를 그리는 모양이다.
        every { getAgentChatMessagesService(DocsFixtures.MEMBER_ID, chatId) } returns AgentChatHistoryResult(
            messages = messages,
            activeTurn = null,
            lastTurn = failedTurn(),
            cursor = null,
            pendingApproval = null,
        )

        mockMvc.perform(get("/v1/agent-chats/{chatId}/messages", chatId).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.messages[0].role").value("USER"))
            .andExpect(jsonPath("$.data.messages[0].scope[0].unavailable").value(false))
            .andExpect(jsonPath("$.data.messages[0].turnId").value(turnId))
            .andExpect(jsonPath("$.data.messages[1].role").value("THINKING"))
            .andExpect(jsonPath("$.data.messages[2].scope[0].title").value(nullValue()))
            .andExpect(jsonPath("$.data.messages[2].scope[0].unavailable").value(true))
            .andExpect(jsonPath("$.data.messages[3].toolEvent.status").value("success"))
            .andExpect(jsonPath("$.data.messages[4].toolEvent.card.fields[1].added[0]").value("버그"))
            .andExpect(jsonPath("$.data.activeTurn").value(nullValue()))
            .andExpect(jsonPath("$.data.lastTurn.status").value("FAILED"))
            .andExpect(jsonPath("$.data.lastTurn.retryable").value(TurnFailureCode.UPSTREAM_ERROR.retryable))
            .andExpect(jsonPath("$.data.cursor").value(nullValue()))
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
                                fieldWithPath("data.messages[].turnId").description(
                                    "이 행을 만든 턴. **화면이 두 벌을 접는 열쇠다** — 진행 중인 턴의 " +
                                        "TOOL·THINKING 행은 히스토리와 스트림 재생 양쪽에서 오고, " +
                                        "이 값이 없으면 같은 도구 카드가 두 개 그려진다. 턴이 지워진 옛 행은 null 이다",
                                ).optional().docsField(
                                    JsonFieldType.STRING,
                                    nullable = true,
                                    contractRequired = true,
                                    pattern = DocsFixtures.TSID_PATTERN,
                                    example = turnId,
                                ),
                                fieldWithPath("data.messages[].role").description(
                                    "메시지 역할. **THINKING 은 모델이 답을 쓰기 전에 흘린 계획 문장**이고 " +
                                        "content 만 든다 — scope 는 비고 toolEvent 는 null 이다",
                                ).docsField(
                                    JsonFieldType.STRING,
                                    example = "USER",
                                    enumValues = AgentChatMessageRole.entries.map { it.name },
                                ),
                                fieldWithPath("data.messages[].content").description("메시지 내용 (TOOL이면 표시용 요약)")
                                    .docsField(JsonFieldType.STRING, example = "질문"),
                                fieldWithPath("data.messages[].scope").description(
                                    "USER 행은 그때 **붙인** 것, ASSISTANT 행은 **실제로 본** 것. 없으면 빈 배열",
                                ).docsField(JsonFieldType.ARRAY),
                                fieldWithPath("data.messages[].scope[].kind").description("범위 종류")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "NOTE",
                                        enumValues = ScopeRefKind.entries.map { it.name },
                                    ),
                                tsidField("data.messages[].scope[].id", "대상의 13자리 TSID", DocsFixtures.NOTE_ID),
                                fieldWithPath("data.messages[].scope[].title").description(
                                    "대상 제목. **지금 못 보는 것이면 null이다** — `unavailable` 이 참인 항목이 그렇다",
                                ).optional().docsField(
                                    JsonFieldType.STRING,
                                    nullable = true,
                                    contractRequired = true,
                                    example = "주간 배포 회의",
                                ),
                                fieldWithPath("data.messages[].scope[].unavailable").description(
                                    "지워졌거나 권한을 잃었다. **둘을 갈라 말하지 않는다** — " +
                                        "갈라 답하면 거기 무언가 있었다는 것이 샌다",
                                ).docsField(JsonFieldType.BOOLEAN, example = "false"),
                                *toolEventFields("data.messages[]."),
                                instantField("data.messages[].createdAt", "메시지 시각"),
                                *turnFields(
                                    "data.activeTurn",
                                    "지금 도는 턴. 없으면 null 이고 그것이 「아무것도 안 돌고 있다」는 뜻이다",
                                ),
                                *turnFields(
                                    "data.lastTurn",
                                    "이 대화의 마지막 턴(확정 여부 무관). 도는 턴이 있으면 activeTurn 과 같은 행을 가리킨다",
                                ),
                                // nullable≠optional — 값이 null 이어도 키는 항상 있으므로 계약은 required 다.
                                fieldWithPath("data.cursor").description(
                                    "도는 턴의 스트림에 붙을 때 GET …/turns/{turnId}/events?after= 에 **그대로** 넣는 재생 시작점. " +
                                        "**messages 가 어디까지 실렸는지와 한 몸이다** — 도는 턴의 안 굳은 구간은 이미 messages 에 " +
                                        "있으므로 이 값이 그 구간의 마지막 프레임이고, 스트림은 그 뒤 새 것만 준다. " +
                                        "승인 대기 중이면 마지막 카드의 entryId 다(카드 뒤에는 아무것도 없다). " +
                                        "도는 턴이 없으면 null 이다. 불투명한 문자열이고 크기 비교를 하지 않는다",
                                ).optional().docsField(
                                    JsonFieldType.STRING,
                                    nullable = true,
                                    contractRequired = true,
                                    example = "1735689600000-0",
                                ),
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
        every {
            resolveToolApprovalService(DocsFixtures.MEMBER_ID, chatId, approvalId, ToolApprovalDecision.APPROVED)
        } returns
            turnId

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/approvals/{approvalId}/resolve", chatId, approvalId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"decision":"APPROVED"}"""),
        )
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.data.turnId").value(turnId))
            .andDo(
                document(
                    identifier = "resolveToolApproval_Success",
                    resourceDetails = agentChatResource(
                        "도구 승인/거절",
                        approvalDescription,
                        "ResolveToolApprovalRequest",
                        "AgentChatTurnStartedResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*approvalPathParameters().toTypedArray()),
                        requestFields(resolveToolApprovalRequestField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.turnId", "재개된 턴의 13자리 TSID. 승인 전과 같은 턴이다", turnId),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            resolveToolApprovalService(DocsFixtures.MEMBER_ID, chatId, approvalId, ToolApprovalDecision.APPROVED)
        }
    }

    @Test
    @WithMockMember
    fun `승인 입력자가 아니면 403을 응답한다`() {
        every { resolveToolApprovalService(any(), any(), any(), any()) } throws NotApprovalOwnerException()

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/approvals/{approvalId}/resolve", chatId, approvalId)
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
                        approvalDescription,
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
    fun `없거나 처리된 승인 요청이면 404를 응답한다`() {
        every { resolveToolApprovalService(any(), any(), any(), any()) } throws ApprovalNotFoundException()

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/approvals/{approvalId}/resolve", chatId, approvalId)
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
                        approvalDescription,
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
    fun `승인을 이을 ai 자리가 없으면 503 이고 다시 보낼 시각이 실린다`() {
        every { resolveToolApprovalService(any(), any(), any(), any()) } throws AgentChatBusyException(10)

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/approvals/{approvalId}/resolve", chatId, approvalId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"decision":"APPROVED"}"""),
        )
            .andExpect(status().isServiceUnavailable)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_AI_BUSY"))
            .andExpect(header().string(HttpHeaders.RETRY_AFTER, "10"))
            .andDo(
                document(
                    identifier = "resolveToolApproval_AgentChatBusyException",
                    resourceDetails = agentChatResource(
                        "도구 승인/거절",
                        approvalDescription,
                        "ResolveToolApprovalRequest",
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*approvalPathParameters().toTypedArray()),
                        responseHeaders(headerWithName(HttpHeaders.RETRY_AFTER).description("다시 눌러도 되는 때까지 초")),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `decision이 APPROVED나 REJECTED가 아니면 400을 응답한다`() {
        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/approvals/{approvalId}/resolve", chatId, approvalId)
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
                        approvalDescription,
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

    @Test
    @WithMockMember
    fun `대화 목록을 조회한다`() {
        every {
            getAgentChatsService(
                DocsFixtures.MEMBER_ID,
                DocsFixtures.WORKSPACE_ID,
                20,
                DocsFixtures.OCCURRED_AT,
                chatId,
            )
        } returns AgentChatListPage(
            listOf(
                AgentChatSummary(
                    chatId,
                    "배포 게이트를 만들어줘",
                    AgentChatTitleSource.QUESTION,
                    Instant.parse("2026-07-22T00:00:02Z"),
                    RunningTurn(turnId, AgentChatTurnStatus.WAITING_APPROVAL),
                ),
                AgentChatSummary(
                    "0K9GVJT2C4Q9Z",
                    "새 대화",
                    AgentChatTitleSource.DEFAULT,
                    Instant.parse("2026-07-21T00:00:00Z"),
                    null,
                ),
            ),
            hasMore = true,
            nextCursor = AgentChatListCursor(Instant.parse("2026-07-21T00:00:00Z"), "0K9GVJT2C4Q9Z"),
        )

        mockMvc.perform(
            get(
                "/v1/workspaces/{workspaceId}/agent-chats",
                DocsFixtures.WORKSPACE_ID,
            )
                .param("limit", "20")
                .param("afterUpdatedAt", DocsFixtures.OCCURRED_AT.toString())
                .param("afterChatId", chatId)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.chats[0].chatId").value(chatId))
            .andExpect(jsonPath("$.data.chats[0].runningTurn.status").value("WAITING_APPROVAL"))
            .andExpect(jsonPath("$.data.chats[1].runningTurn").value(nullValue()))
            .andExpect(jsonPath("$.data.chats[1].title").value("새 대화"))
            .andExpect(jsonPath("$.data.hasMore").value(true))
            .andExpect(jsonPath("$.data.nextUpdatedAt").value("2026-07-21T00:00:00Z"))
            .andExpect(jsonPath("$.data.nextChatId").value("0K9GVJT2C4Q9Z"))
            .andDo(
                document(
                    identifier = "getAgentChats_Success",
                    resourceDetails = agentChatResource(
                        "대화 목록 조회",
                        chatsDescription,
                        responseSchema = "AgentChatsResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID),
                        ),
                        queryParameters(
                            parameterWithName("limit")
                                .description("한 쪽 크기. 보내지 않으면 50개")
                                .docsParameter(optional = true, example = 20, minimum = 1, maximum = 100),
                            parameterWithName("afterUpdatedAt")
                                .description(
                                    "이어 읽기 커서의 마지막 활동 시각(1970-01-01T00:00:00Z ~ 9999-12-31T23:59:59.999999Z, 밖이면 짝 여부와 무관하게 400). 응답의 nextUpdatedAt 을 그대로 보낸다. afterChatId 와 함께 보낸다",
                                )
                                .docsParameter(
                                    optional = true,
                                    example = DocsFixtures.OCCURRED_AT.toString(),
                                    format = "date-time",
                                ),
                            parameterWithName("afterChatId")
                                .description("커서의 짝. 같은 시각 안에서 이 id 보다 작은 것부터. 응답의 nextChatId 를 그대로 보낸다")
                                .docsParameter(optional = true, example = chatId, pattern = DocsFixtures.TSID_PATTERN),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.hasMore")
                                    .description("뒤에 더 있는지")
                                    .docsField(JsonFieldType.BOOLEAN, example = false),
                                fieldWithPath("data.nextUpdatedAt")
                                    .description("다음 요청의 afterUpdatedAt. hasMore 가 false 면 null")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        nullable = true,
                                        example = "2026-07-21T00:00:00Z",
                                        format = "date-time",
                                        contractRequired = true,
                                    ),
                                tsidField(
                                    "data.nextChatId",
                                    "다음 요청의 afterChatId. hasMore 가 false 면 null",
                                    chatId,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                                fieldWithPath("data.chats").description("대화 목록. updatedAt 내림차순")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.chats[].chatId", "대화의 13자리 TSID", chatId),
                                fieldWithPath("data.chats[].title").description(
                                    "대화 제목. **절대 null 이 아니다** — 빈 값이면 「새 대화」다",
                                ).docsField(JsonFieldType.STRING, example = "배포 게이트를 만들어줘"),
                                titleSourceField("data.chats[].titleSource", "QUESTION"),
                                instantField("data.chats[].updatedAt", "마지막 활동 시각. 이름 변경·AI 제목은 이 값을 안 바꾼다"),
                                fieldWithPath("data.chats[].runningTurn").description(
                                    "살아 있는 턴. 없으면 null 이고 그때 이 줄에는 배지가 안 붙는다. " +
                                        "**본문도 대기 중인 승인도 안 싣는다** — 목록은 폴링으로 돌고 " +
                                        "50개분 본문이 주기마다 흐를 이유가 없다",
                                ).optional().docsField(JsonFieldType.OBJECT, nullable = true, contractRequired = true),
                                tsidField("data.chats[].runningTurn.turnId", "도는 턴의 13자리 TSID", turnId),
                                fieldWithPath("data.chats[].runningTurn.status").description(
                                    "**둘뿐이다** — IN_PROGRESS 와 WAITING_APPROVAL. 확정된 턴은 여기 안 들어온다",
                                ).optional().docsField(
                                    JsonFieldType.STRING,
                                    contractRequired = true,
                                    example = "WAITING_APPROVAL",
                                    enumValues = AgentChatTurnStatus.LIVE.map { it.name },
                                ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    /** 없는 워크스페이스와 남의 워크스페이스를 **같은 오류로 접는다** — 갈라 답하면 존재가 샌다. */
    @Test
    @WithMockMember
    fun `대화 목록의 쪽 크기나 커서 시각이 범위를 벗어나면 잘못된 요청을 응답한다`() {
        listOf("0", "101").forEach { limit ->
            mockMvc.perform(
                get("/v1/workspaces/{workspaceId}/agent-chats", DocsFixtures.WORKSPACE_ID)
                    .param("limit", limit)
                    .accept(MediaType.APPLICATION_JSON),
            ).andExpect(status().isBadRequest)
        }
        listOf("+1000000000-01-01T00:00:00Z", "1969-12-31T23:59:59.999999Z", "+10000-01-01T00:00:00Z").forEach { at ->
            mockMvc.perform(
                get("/v1/workspaces/{workspaceId}/agent-chats", DocsFixtures.WORKSPACE_ID)
                    .param("afterUpdatedAt", at)
                    .param("afterChatId", chatId)
                    .accept(MediaType.APPLICATION_JSON),
            ).andExpect(status().isBadRequest)
        }

        verify(exactly = 0) { getAgentChatsService(any(), any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `워크스페이스 멤버가 아니면 목록이 404 다`() {
        every { getAgentChatsService(any(), any()) } throws WorkspaceNotFoundException()

        mockMvc.perform(
            get(
                "/v1/workspaces/{workspaceId}/agent-chats",
                DocsFixtures.WORKSPACE_ID,
            ).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getAgentChats_WorkspaceNotFoundException",
                    resourceDetails = agentChatResource(
                        "대화 목록 조회",
                        chatsDescription,
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun titleSourceField(path: String, example: String) = fieldWithPath(path).description(
        "제목이 어디서 왔나(DEFAULT 새 대화 · QUESTION 첫 질문 · AI 첫 답변 뒤 요약 · USER 사용자가 지음). " +
            "표시용이 아니다 — 모르는 클라이언트는 무시해도 된다",
    ).docsField(JsonFieldType.STRING, example = example, enumValues = AgentChatTitleSource.entries.map { it.name })

    private fun turnPathParameters() = listOf(
        tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId),
        tsidParameter("turnId", "중지할 턴의 13자리 TSID", turnId),
    )

    private fun approvalPathParameters() = listOf(
        tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId),
        tsidParameter("approvalId", "승인 요청의 13자 TSID (heymoa-ai 발급)", approvalId),
    )

    private fun resolveToolApprovalRequestField() =
        fieldWithPath("decision").description("승인 결정 (APPROVED: 도구 실행 재개, REJECTED: 도구 미실행)")
            .docsField(JsonFieldType.STRING, enumValues = listOf("APPROVED", "REJECTED"), example = "APPROVED")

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
