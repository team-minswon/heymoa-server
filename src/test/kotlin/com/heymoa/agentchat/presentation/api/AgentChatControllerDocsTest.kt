package com.heymoa.agentchat.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.agentchat.application.AgentChatEventBuffer
import com.heymoa.agentchat.application.AgentChatEventLog
import com.heymoa.agentchat.application.AgentChatEventPublishHandler
import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.application.CancelAgentChatTurnService
import com.heymoa.agentchat.application.CreateAgentChatService
import com.heymoa.agentchat.application.GetAgentChatMessagesService
import com.heymoa.agentchat.application.GetAgentChatsService
import com.heymoa.agentchat.application.RelayAgentChatMessageService
import com.heymoa.agentchat.application.StartAgentChatTurnHandler
import com.heymoa.agentchat.application.StartedTurn
import com.heymoa.agentchat.application.SubscribeAgentChatEventsService
import com.heymoa.agentchat.application.ToolApprovalResolutionHandler
import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.AgentChatEventStream
import com.heymoa.agentchat.application.dto.AgentChatHistoryResult
import com.heymoa.agentchat.application.dto.AgentChatMessageResult
import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.AgentChatSummary
import com.heymoa.agentchat.application.dto.ClaimedApproval
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.application.dto.RunningTurn
import com.heymoa.agentchat.application.dto.ToolEventResult
import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.application.exception.ScopeOutOfWorkspaceException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.presentation.api.dto.SendAgentChatMessageRequest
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
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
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

@WebMvcTest(AgentChatController::class)
class AgentChatControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var createAgentChatService: CreateAgentChatService

    @MockkBean
    private lateinit var getAgentChatMessagesService: GetAgentChatMessagesService

    @MockkBean
    private lateinit var getAgentChatsService: GetAgentChatsService

    @MockkBean
    private lateinit var relayAgentChatMessageService: RelayAgentChatMessageService

    @MockkBean
    private lateinit var toolApprovalResolutionHandler: ToolApprovalResolutionHandler

    @MockkBean
    private lateinit var cancelAgentChatTurnService: CancelAgentChatTurnService

    @MockkBean
    private lateinit var startAgentChatTurnHandler: StartAgentChatTurnHandler

    @MockkBean
    private lateinit var turnRepository: AgentChatTurnRepository

    @MockkBean
    private lateinit var eventBuffer: AgentChatEventBuffer

    @MockkBean
    private lateinit var eventPublishHandler: AgentChatEventPublishHandler

    @MockkBean
    private lateinit var subscribeAgentChatEventsService: SubscribeAgentChatEventsService

    @MockkBean
    private lateinit var eventLog: AgentChatEventLog

    @MockkBean(name = "agentChatTurnExecutor")
    private lateinit var turnExecutor: TaskExecutor

    @MockkBean(name = "agentChatSubscriptionExecutor")
    private lateinit var subscriptionExecutor: TaskExecutor

    private val chatId = "0K9GVJT2C4Q2A"
    private val turnId = "0K9GVJT2C4Q3B"

    /**
     * 턴 하나의 필드 넷. `activeTurn`·`lastTurn` 이 같은 모양이라 한 곳에서 만든다 —
     * 두 벌로 적으면 한쪽만 고쳐진다.
     */
    private fun turnFields(prefix: String, description: String) = arrayOf(
        // **키는 언제나 나가고 값만 null 이다.** `.optional()` 은 snippet 이 null 값을 허용하게
        // 하는 것이고, 그것만 두면 생성 계약에서 **키 자체가 생략 가능**해진다 —
        // 화면이 `undefined` 와 `null` 을 갈라 다뤄야 하는 차이다.
        fieldWithPath(prefix).description(description).optional()
            .docsField(JsonFieldType.OBJECT, nullable = true, contractRequired = true),
        tsidField("$prefix.turnId", "턴의 13자리 TSID", turnId),
        fieldWithPath("$prefix.status").description("턴 상태")
            .docsField(
                JsonFieldType.STRING,
                example = "FAILED",
                enumValues = AgentChatTurnStatus.entries.map { it.name },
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
        tsidField("$prefix.pendingApproval.approvalId", "승인 요청의 13자리 TSID", "0K9GVJT2C4Q7F"),
        fieldWithPath("$prefix.pendingApproval.tool").description("승인을 기다리는 도구 이름")
            .optional().docsField(JsonFieldType.STRING, contractRequired = true, example = "linear.create_issue"),
        fieldWithPath("$prefix.pendingApproval.summary").description("카드에 띄울 한 줄 요약")
            .optional()
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                example = "Linear 이슈를 만듭니다",
            ),
        fieldWithPath("$prefix.pendingApproval.args").description(
            "도구 인자. **서버가 해석하지 않은 값 그대로**이고 도구마다 모양이 다르다. " +
                "인자 없는 도구와 옛 행은 null 이고 그때 카드는 요약만으로 묻는다",
        ).optional().docsField(
            JsonFieldType.STRING,
            nullable = true,
            contractRequired = true,
            example = "{\"title\":\"배포 게이트\"}",
        ),
        fieldWithPath("$prefix.retryable").description(
            "지금 다시 눌러도 되나. **저장된 값이 아니라 현재 정책에서 파생한다** — " +
                "정책이 바뀌면 옛 행의 배너도 같이 바뀐다",
        ).docsField(JsonFieldType.BOOLEAN, example = "true"),
    )

    /**
     * 실패로 굳은 턴. 엔티티에 전이 메서드가 없어서(불변식이 SQL 에 산다) 목으로 만든다 —
     * 그 부재가 이 저장소의 설계이지 빠뜨린 것이 아니다.
     */
    private fun failedTurn(): AgentChatTurn = mockk<AgentChatTurn>().also {
        every { it.id } returns turnId
        every { it.status } returns AgentChatTurnStatus.FAILED
        every { it.failureCode } returns TurnFailureCode.UPSTREAM_ERROR
    }

    /**
     * 프레임 목록을 순서대로 주고 끝나는 구독. 마지막이 스트림을 닫는 프레임이라 펌프가
     * 스스로 나간다 — 안 그러면 `poll` 이 계속 null 을 주며 하트비트만 쏜다.
     */
    private fun streamOf(vararg frames: Pair<String, String>): AgentChatEventBuffer.Subscription {
        val subscription = mockk<AgentChatEventBuffer.Subscription>(relaxed = true)
        every { subscription.poll(any()) } returnsMany frames.mapIndexed { index, (name, data) ->
            AgentChatEvent(chatId, index + 1L, name, data)
        }
        return subscription
    }

    /** 번호를 직접 매긴다 — 지난 턴과 새 턴을 번호로 가르는 검사가 쓴다. */
    private fun numberedStreamOf(vararg frames: Triple<Long, String, String>): AgentChatEventBuffer.Subscription {
        val subscription = mockk<AgentChatEventBuffer.Subscription>(relaxed = true)
        every { subscription.poll(any()) } returnsMany frames.map { (seq, name, data) ->
            AgentChatEvent(chatId, seq, name, data)
        }
        return subscription
    }

    /**
     * ★ **중지한 답의 꼬리가 다음 질문의 답 자리에 흐르던 자리.**
     *
     * 「중지」는 턴 행을 굳히고 `turn_cancelled` 를 쏘지만 릴레이는 그것을 최대
     * `PROGRESS_INTERVAL`(1.5초) 동안 모른다. 그 사이의 토큰은 재생 울타리 **뒤**에
     * 쌓이고, 다음 질문의 구독이 붙는 순간 통째로 부어졌다 — 화면에서는 2번 답 자리에
     * 1번 답의 나머지가 먼저 흐르다가, 2번의 `message_end` 가 본문을 갈아치우며 제자리를
     * 찾는 것으로 보였다.
     *
     * `startSeq`(이 턴 직전의 마지막 번호) 아래는 정의상 지난 턴의 것이라 버린다.
     */
    @Test
    @WithMockMember
    fun `중지한 턴의 늦은 토큰은 다음 질문의 스트림에 안 섞인다`() {
        val note = ScopeRef(ScopeRefKind.NOTE, DocsFixtures.NOTE_ID, "주간 배포 회의")
        every {
            relayAgentChatMessageService.requireOwnedChatWithScope(any(), any(), any(), any())
        } returns listOf(note)
        // 1번 턴이 40번까지 쓰고 중지됐다. 2번 턴은 그 뒤부터 쓴다.
        every { startAgentChatTurnHandler.start(any(), any(), any(), any()) } returns
            StartedTurn(turnId, 40)
        every { eventPublishHandler.publish(chatId, any(), any()) } just Runs
        every { turnExecutor.execute(any()) } answers { firstArg<Runnable>().run() }
        every { subscriptionExecutor.execute(any()) } answers { firstArg<Runnable>().run() }
        every { relayAgentChatMessageService.relay(any(), any(), any(), any(), any()) } just Runs
        every { eventBuffer.subscribe(chatId) } returns numberedStreamOf(
            // 취소를 아직 모르는 릴레이가 미는 1번 턴의 꼬리.
            // **표시는 ASCII 로 둔다** — 본문을 바이트로 읽는 단언이라 한글이면 깨져서
            // 「안 들어 있다」가 저절로 참이 된다. 그러면 검사가 실제를 안 보게 된다.
            Triple(38L, "token", """{"delta":"STALE-TAIL"}"""),
            Triple(39L, "token", """{"delta":"STALE-MORE"}"""),
            // 2번 턴의 프레임.
            Triple(41L, "turn_started", """{"turnId":"$turnId","startSeq":40}"""),
            Triple(42L, "token", """{"delta":"FRESH"}"""),
            Triple(43L, "message_end", """{"messageId":"m2","content":"FRESH-ANSWER"}"""),
        )

        val mvcResult = mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content("""{"message":"두 번째 질문","noteIds":["${DocsFixtures.NOTE_ID}"]}"""),
        )
            .andExpect(request().asyncStarted())
            .andReturn()

        mockMvc.perform(asyncDispatch(mvcResult))
            .andExpect(status().isOk)
            .andExpect(content().string(not(containsString("STALE-TAIL"))))
            .andExpect(content().string(not(containsString("STALE-MORE"))))
            .andExpect(content().string(containsString("FRESH")))
            .andExpect(content().string(containsString("event:message_end")))
    }

    private val approvalId = "0K9GVJT2C4Q7F"

    // 같은 operation의 모든 테스트에서 동일해야 한다.
    private val approvalDescription =
        "승인 카드에 대한 응답. **새 SSE 를 돌려준다** — 답의 나머지 절반이 이 스트림으로 온다. " +
            "본문은 decision 한 필드뿐이고 질문과 범위는 그 턴의 USER 행에서 다시 읽는다. " +
            "after 는 이어받기와 같은 뜻이고, 생략하면 이 재개가 뗀 블록의 시작으로 떨어진다. " +
            "그 승인을 부른 본인만 호출할 수 있다 — 아니면 403. " +
            "승인 요청이 없거나 이미 처리·만료됐으면 404, decision 이 APPROVED/REJECTED 가 아니면 400이다."

    // 같은 operation의 모든 테스트에서 동일해야 한다.
    private val historyDescription =
        "채팅 세션의 표시용 메시지를 시간순 조회한다. TOOL 메시지는 승인/도구 실행 기록(toolEvent)을 포함한다."

    // 같은 operation의 모든 테스트에서 동일해야 한다.
    private val createChatDescription =
        "워크스페이스 아래에 대화를 하나 만든다. 제목을 생략하면 기본값(\"새 대화\")으로 만든다. " +
            "**범위(어느 회의록·프로젝트를 볼지)는 대화가 아니라 메시지마다 붙는다.** " +
            "호출자가 워크스페이스의 멤버가 아니면 존재 여부를 은닉하기 위해 404로 응답한다."

    // 같은 operation의 모든 테스트에서 동일해야 한다.
    private val sendMessageDescription =
        "메시지를 heymoa-ai로 중계하고 SSE(text/event-stream)로 passthrough한다. " +
            "이벤트 페이로드 계약은 AsyncAPI(asyncapi-web-server.yml) 참고. " +
            "검증은 스트림을 열기 전에 끝난다 — 없거나 소유하지 않은 채팅은 404, " +
            "범위 상한(20) 초과·잘못된 TSID·워크스페이스 밖 id는 400이다. " +
            "409는 실패가 아니라 재진입 신호다: 이미 도는 턴이 있으면 details[0] 의 activeTurnId 로 " +
            "그 턴을 이어받고(오류 배너로 그리면 눌러도 또 막혀 무한 루프가 된다), " +
            "동시 구독 상한을 넘겼으면 턴은 계속 도니 잠시 뒤 다시 붙어 버퍼부터 이어받으면 된다."

    // 같은 operation의 모든 테스트에서 동일해야 한다.
    private val cancelTurnDescription =
        "도는 턴을 세운다. **멱등이다** — 이미 끝난 턴에 눌러도 204다. " +
            "답이 막 끝난 순간에 누른 것은 경합이지 오류가 아니다. " +
            "DELETE 로 쓰지 않는 이유: 턴 행은 CANCELLED 로 남고 lastTurn 이 그것을 읽는다. " +
            "소유권 판정이 턴 판정보다 먼저라 없거나 소유하지 않은 대화는 404로 끝나 남의 턴 존재가 새지 않고, " +
            "그 대화에 그 턴이 없으면 **대화 없음(AGENT_CHAT_NOT_FOUND)으로 접지 않은** 별도 404다."

    @Test
    @WithMockMember
    fun `채팅 세션을 생성한다`() {
        // **요청 본문에 workspaceId가 없다** — 경로가 말한다.
        every {
            createAgentChatService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID, CreateAgentChatCommand("질문"))
        } returns AgentChatResult(
            chatId,
            DocsFixtures.WORKSPACE_ID,
            "질문",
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
        // 비멤버에게는 403이 아니라 404로 응답해 워크스페이스 존재 여부를 은닉한다.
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
    fun `메시지를 전송하고 SSE로 중계한다`() {
        val note = ScopeRef(ScopeRefKind.NOTE, DocsFixtures.NOTE_ID, "주간 배포 회의")
        every {
            relayAgentChatMessageService.requireOwnedChatWithScope(
                DocsFixtures.MEMBER_ID,
                chatId,
                listOf(DocsFixtures.NOTE_ID),
                emptyList(),
            )
        } returns listOf(note)
        every { startAgentChatTurnHandler.start(DocsFixtures.MEMBER_ID, chatId, "안녕", listOf(note)) } returns
            StartedTurn(turnId, 0)
        every { eventPublishHandler.publish(chatId, any(), any()) } just Runs
        // 두 풀 다 그 자리에서 돌린다 — 이 검사가 보는 것은 선에 나가는 프레임이지 스레드가 아니다.
        every { turnExecutor.execute(any()) } answers { firstArg<Runnable>().run() }
        every { subscriptionExecutor.execute(any()) } answers { firstArg<Runnable>().run() }
        // 릴레이는 이제 버퍼로 발행하고 끝난다. 선에 나가는 것은 **펌프가 구독에서 꺼낸 것**이라,
        // 계약이 되는 프레임을 구독 쪽에서 준다.
        every { eventBuffer.subscribe(chatId) } returns streamOf(
            "turn_started" to """{"turnId":"$turnId","startSeq":0}""",
            "token" to """{"delta":"안"}""",
            "message_end" to """{"messageId":"m1","content":"안녕하세요"}""",
        )
        every { relayAgentChatMessageService.relay(any(), any(), any(), any(), any()) } just Runs

        val mvcResult = mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content("""{"message":"안녕","noteIds":["${DocsFixtures.NOTE_ID}"]}"""),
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
            // **turnId 를 선에 실어 주는 유일한 자리다.** 빠지면 중지가 아예 안 눌린다.
            .andExpect(content().string(containsString("event:turn_started")))
            .andExpect(content().string(containsString(turnId)))
            .andExpect(content().string(containsString("event:token")))
            .andExpect(content().string(containsString("event:message_end")))
            .also {
                // ★ **위 단언은 이 검사가 스스로 넣은 프레임을 본다.** `eventBuffer.subscribe` 를
                // 목으로 세우면서 `turn_started` 를 직접 넣어 뒀으므로, 컨트롤러가 그것을
                // **발행하지 않아도** 선에는 나간다 — 실제로 발행을 통째로 막아 봐도 초록이었다.
                //
                // **`turnId` 를 선에 실어 주는 유일한 자리다.** 빠지면 화면이 중지 버튼을 못
                // 그리고, 승인 카드로 잠긴 대화를 푸는 수단이 사라진다. 그래서 프레임이 아니라
                // **발행 자체**를 본다.
                verify(exactly = 1) {
                    eventPublishHandler.publish(
                        chatId,
                        "turn_started",
                        match { it.contains(turnId) && it.contains("startSeq") },
                    )
                }
            }
            .andDo(
                document(
                    identifier = "sendAgentChatMessage_Success",
                    resourceDetails = agentChatResource(
                        "메시지 전송 (SSE 중계)",
                        sendMessageDescription,
                        "SendAgentChatMessageRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        requestFields(
                            fieldWithPath("message").description(
                                "유저 메시지 (공백만으로 구성 불가). 범위를 가리키는 자리는 " +
                                    "@[제목](noteId:…) 마커로 실리지만 **스키마가 강제하지 않는다** — " +
                                    "마커 없는 문장도 유효하다.",
                            )
                                .docsField(
                                    JsonFieldType.STRING,
                                    minLength = 1,
                                    // 공백만(" ", "\t")은 런타임(@NotBlank)에서 거부되므로 계약에도 비공백 패턴을 명시한다.
                                    pattern = "[\\s\\S]*\\S[\\s\\S]*",
                                    example = "안녕",
                                ),
                            // 상한과 원소 제약을 계약에 싣는다. 안 실으면 생성 클라이언트가
                            // unknown[] 을 만들어 **런타임이 거부하는 값을 타입이 통과시킨다.**
                            fieldWithPath("noteIds").description(
                                "이 턴에 볼 회의록. 기본은 빈 배열",
                            ).optional().docsField(
                                JsonFieldType.ARRAY,
                                maxItems = SendAgentChatMessageRequest.MAX_SCOPE_ITEMS,
                                itemType = "string",
                                itemPattern = DocsFixtures.TSID_PATTERN,
                                itemExample = DocsFixtures.NOTE_ID,
                            ),
                            fieldWithPath("projectIds").description(
                                "이 턴에 볼 프로젝트. 기본은 빈 배열",
                            ).optional().docsField(
                                JsonFieldType.ARRAY,
                                maxItems = SendAgentChatMessageRequest.MAX_SCOPE_ITEMS,
                                itemType = "string",
                                itemPattern = DocsFixtures.TSID_PATTERN,
                                itemExample = DocsFixtures.PROJECT_ID,
                            ),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            relayAgentChatMessageService.relay(DocsFixtures.MEMBER_ID, chatId, turnId, "안녕", listOf(note))
        }
    }

    @Test
    @WithMockMember
    fun `없는 채팅에 메시지 전송은 404를 응답한다`() {
        // 소유권 검증은 스트림을 열기 전 동기 단계라, 없는 채팅은 SSE가 아니라 일반 404로 응답한다.
        every {
            relayAgentChatMessageService.requireOwnedChatWithScope(any(), any(), any(), any())
        } throws AgentChatNotFoundException()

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
     * `List<@Size(min = 13, max = 13) String>` 은 **타입 인자 제약**이라 컨테이너에 `@Valid` 가
     * 걸려야 물린다. 조용히 안 물리면 13자가 아닌 id 가 그대로 DAO 까지 흘러간다 — 컴파일도
     * 통과하고 눈으로도 안 보이는 종류라, 실제로 400 이 나는지 확인한다.
     */
    @Test
    @WithMockMember
    fun `범위 상한을 넘거나 id 길이가 13이 아니면 스트림을 열기 전에 400이다`() {
        val tooMany = (1..21).joinToString(",") { """"${DocsFixtures.NOTE_ID}"""" }
        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                .content("""{"message":"안녕","noteIds":[$tooMany]}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                .content("""{"message":"안녕","projectIds":["짧다"]}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andDo(
                document(
                    identifier = "sendAgentChatMessage_BadRequest",
                    resourceDetails = agentChatResource(
                        "메시지 전송 (SSE 중계)",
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

        // Jackson 의 코틀린 모듈은 기본값에서 `List<String>` 안의 null 원소를 통과시킨다 —
        // 선언 타입만 보고 「올 수 없다」로 읽으면 그 값이 검증 코드까지 흘러가 500이 된다.
        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                .content("""{"message":"안녕","noteIds":[null]}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))

        // 스키마에서 걸리므로 소유권 검증조차 안 불린다.
        verify(exactly = 0) {
            relayAgentChatMessageService.requireOwnedChatWithScope(any(), any(), any(), any())
        }
    }

    /**
     * **400이 스트림보다 먼저다.** SSE 헤더가 한 번 나가면 상태 코드를 되돌릴 방법이 없어서,
     * 경계 검증은 `SseEmitter`를 만들기 전 동기 구간에서 끝나야 한다. `Content-Type`이
     * `application/json`이라는 것이 그 순서를 붙드는 증거다 — `text/event-stream`이 찍혀 있으면
     * 이미 스트림이 열린 뒤라는 뜻이다.
     */
    @Test
    @WithMockMember
    fun `범위가 워크스페이스 밖이면 스트림을 열기 전에 400이다`() {
        every {
            relayAgentChatMessageService.requireOwnedChatWithScope(any(), any(), any(), any())
        } throws ScopeOutOfWorkspaceException("이 워크스페이스에 없는 회의록이 포함됐습니다.")

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                .content("""{"message":"안녕","noteIds":["${DocsFixtures.NOTE_ID}"]}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.error.code").value("SCOPE_OUT_OF_WORKSPACE"))
            // 어느 id가 밖이었는지는 안 싣는다 — 갈라 답하면 남의 워크스페이스 존재가 샌다.
            .andExpect(jsonPath("$.error.message").value(not(containsString(DocsFixtures.NOTE_ID))))
            .andDo(
                document(
                    identifier = "sendAgentChatMessage_ScopeOutOfWorkspaceException",
                    resourceDetails = agentChatResource(
                        "메시지 전송 (SSE 중계)",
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

        // 검증이 스트림보다 먼저라서 중계는 아예 안 불린다.
        verify(exactly = 0) { relayAgentChatMessageService.relay(any(), any(), any(), any(), any()) }
    }

    /**
     * **거부가 조용히 사라지면 안 된다.** 턴 행이 이미 있어서, 안 알리면 화면이 영원히
     * 스피너를 돈다. 재시도 가능으로 알려 사용자가 다시 누를 수 있게 한다.
     */
    @Test
    @WithMockMember
    fun `턴 실행이 거부되면 실패로 굳히고 재시도 가능으로 알린다`() {
        val note = ScopeRef(ScopeRefKind.NOTE, DocsFixtures.NOTE_ID, "주간 배포 회의")
        every {
            relayAgentChatMessageService.requireOwnedChatWithScope(any(), any(), any(), any())
        } returns listOf(note)
        every { startAgentChatTurnHandler.start(any(), any(), any(), any()) } returns StartedTurn(turnId, 0)
        every { eventPublishHandler.publish(chatId, any(), any()) } just Runs
        every { eventBuffer.subscribe(chatId) } returns streamOf(
            "turn_failed" to """{"turnId":"$turnId","code":"CAPACITY_EXCEEDED","retryable":true}""",
        )
        every { subscriptionExecutor.execute(any()) } answers { firstArg<Runnable>().run() }
        // 턴 풀이 가득 찼다.
        every { turnExecutor.execute(any()) } throws TaskRejectedException("가득 찼습니다")
        every {
            turnRepository.settle(turnId, AgentChatTurnStatus.FAILED, TurnFailureCode.CAPACITY_EXCEEDED, any())
        } returns true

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
            .andExpect(content().string(containsString("event:turn_failed")))
            .andExpect(content().string(containsString("CAPACITY_EXCEEDED")))

        // 굳힌 쪽만 쏜다 — 두 벌이 되면 화면에 실패가 둘 뜬다.
        verify(exactly = 1) {
            turnRepository.settle(turnId, AgentChatTurnStatus.FAILED, TurnFailureCode.CAPACITY_EXCEEDED, any())
        }
        // ★ **굳히는 것만으로는 부족하다.** 위 본문 단언도 이 검사가 넣은 프레임을 본다.
        // 발행이 빠지면 턴은 DB 에서 FAILED 인데 **선에는 아무것도 안 간다** — 붙어 있는
        // 구독이 절대 상한(30분)까지 하트비트만 받으며 스피너를 돈다.
        verify(exactly = 1) {
            eventPublishHandler.publish(
                chatId,
                "turn_failed",
                match { it.contains(turnId) && it.contains("CAPACITY_EXCEEDED") },
            )
        }
    }

    /**
     * **409는 실패가 아니라 재진입 신호다.** 화면이 이것을 오류 배너 + 「다시 보내기」로 그리면
     * 눌러도 또 막혀 무한 루프가 된다. `activeTurnId` 가 계약에 없으면 그 구분을 못 한다.
     */
    @Test
    @WithMockMember
    fun `도는 중에 또 보내면 409 이고 도는 턴의 id 가 실린다`() {
        every {
            relayAgentChatMessageService.requireOwnedChatWithScope(any(), any(), any(), any())
        } returns emptyList()
        every { startAgentChatTurnHandler.start(any(), any(), any(), any()) } throws
            AgentChatTurnInProgressException(turnId)

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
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
                        "메시지 전송 (SSE 중계)",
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

    /** 여기서 거부되는 것은 **연결**이다. 턴은 계속 돌고, 다시 붙으면 이어받는다. */
    @Test
    @WithMockMember
    fun `구독 상한을 넘기면 503 이고 턴은 계속 돈다`() {
        every {
            relayAgentChatMessageService.requireOwnedChatWithScope(any(), any(), any(), any())
        } returns emptyList()
        every { startAgentChatTurnHandler.start(any(), any(), any(), any()) } returns StartedTurn(turnId, 0)
        every { eventPublishHandler.publish(chatId, any(), any()) } just Runs
        every { eventBuffer.subscribe(chatId) } returns mockk(relaxed = true)
        every { turnExecutor.execute(any()) } just Runs
        every { subscriptionExecutor.execute(any()) } throws TaskRejectedException("가득 찼습니다")

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/messages", chatId)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                .content("""{"message":"안녕"}"""),
        )
            .andExpect(status().isServiceUnavailable)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_CAPACITY_EXCEEDED"))
            .andDo(
                document(
                    identifier = "sendAgentChatMessage_AgentChatSubscriptionRejectedException",
                    resourceDetails = agentChatResource(
                        "메시지 전송 (SSE 중계)",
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

        // **턴은 이미 떠 있어야 한다.** 구독보다 먼저 올리는 순서가 그것을 만든다.
        verify(exactly = 1) { turnExecutor.execute(any()) }
    }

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
                        pathParameters(
                            tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId),
                            tsidParameter("turnId", "중지할 턴의 13자리 TSID", turnId),
                        ),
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
                    resourceDetails = agentChatResource(
                        "턴 중지",
                        cancelTurnDescription,
                    ),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId),
                            tsidParameter("turnId", "중지할 턴의 13자리 TSID", turnId),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { cancelAgentChatTurnService(DocsFixtures.MEMBER_ID, chatId, turnId) }
    }

    /** 접으면 화면이 「대화가 사라졌다」로 읽고 통째로 다시 연다 — 대화는 멀쩡하다. */
    @Test
    @WithMockMember
    fun `그 대화에 없는 턴을 중지하면 404 이고 대화 없음과 코드가 다르다`() {
        every {
            cancelAgentChatTurnService(any(), any(), any())
        } throws AgentChatTurnNotFoundException()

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
                        pathParameters(
                            tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId),
                            tsidParameter("turnId", "중지할 턴의 13자리 TSID", turnId),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `채팅 히스토리를 조회한다`() {
        // **네 행이 다 같은 turnId 를 든다.** 화면이 이 값으로 히스토리와 스트림 백로그의
        // 두 벌을 접는다 — 없으면 진행 중인 턴의 도구 카드가 두 개 그려진다.
        val messages = listOf(
            // USER 행은 **그때 붙인 것**을 든다.
            AgentChatMessageResult(
                turnId,
                AgentChatMessageRole.USER,
                "질문",
                listOf(ScopeRef(ScopeRefKind.NOTE, DocsFixtures.NOTE_ID, "주간 배포 회의")),
                null,
                Instant.parse("2026-07-22T00:00:00Z"),
            ),
            // 생각은 **문장 하나뿐이다.** 범위도 도구도 안 붙는다 (03-계약 §5).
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
            // 실행 결과 tee — status/url만 있고 decision은 null이다.
            AgentChatMessageResult(
                turnId,
                AgentChatMessageRole.TOOL,
                "Linear APP-123 생성",
                emptyList(),
                ToolEventResult("linear.create_issue", null, "success", "https://linear.app/heymoa/issue/APP-123"),
                Instant.parse("2026-07-22T00:00:02Z"),
            ),
        )
        // 도는 턴이 없고 앞 답이 실패로 끝난 상태. 화면이 「다시 시도」 배너를 그리는 모양이다.
        every { getAgentChatMessagesService(DocsFixtures.MEMBER_ID, chatId) } returns AgentChatHistoryResult(
            messages = messages,
            activeTurn = null,
            lastTurn = failedTurn(),
            cursor = 128,
            pendingApproval = null,
        )

        mockMvc.perform(get("/v1/agent-chats/{chatId}/messages", chatId).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.messages[0].role").value("USER"))
            .andExpect(jsonPath("$.data.messages[0].toolEvent").value(nullValue()))
            .andExpect(jsonPath("$.data.messages[0].scope[0].title").value("주간 배포 회의"))
            .andExpect(jsonPath("$.data.messages[0].scope[0].unavailable").value(false))
            // 모든 행이 턴을 든다.
            .andExpect(jsonPath("$.data.messages[0].turnId").value(turnId))
            // 생각은 content 만 든다.
            .andExpect(jsonPath("$.data.messages[1].role").value("THINKING"))
            .andExpect(jsonPath("$.data.messages[1].toolEvent").value(nullValue()))
            .andExpect(jsonPath("$.data.messages[1].scope").isEmpty)
            // 사라진 것과 권한이 없는 것을 안 가른다.
            .andExpect(jsonPath("$.data.messages[2].scope[0].title").value(nullValue()))
            .andExpect(jsonPath("$.data.messages[2].scope[0].unavailable").value(true))
            .andExpect(jsonPath("$.data.messages[3].toolEvent.status").value("success"))
            .andExpect(jsonPath("$.data.activeTurn").value(nullValue()))
            .andExpect(jsonPath("$.data.lastTurn.status").value("FAILED"))
            // **저장된 값이 아니라 지금 정책이다.** 정책이 바뀌면 옛 행의 배너도 같이 바뀐다.
            .andExpect(jsonPath("$.data.lastTurn.retryable").value(TurnFailureCode.UPSTREAM_ERROR.retryable))
            // **블록 천장(agent_chats.last_seq)이 아니라 굳은 마지막 번호다.**
            .andExpect(jsonPath("$.data.cursor").value(128))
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
                                        "TOOL·THINKING 행은 히스토리와 스트림 백로그 양쪽에서 오고, " +
                                        "이 값이 없으면 같은 도구 카드가 두 개 그려진다. " +
                                        "턴이 지워진 옛 행은 null 이다",
                                ).optional().docsField(
                                    JsonFieldType.STRING,
                                    nullable = true,
                                    contractRequired = true,
                                    pattern = DocsFixtures.TSID_PATTERN,
                                    minLength = 13,
                                    maxLength = 13,
                                    example = turnId,
                                ),
                                fieldWithPath("data.messages[].role").description(
                                    "메시지 역할. **THINKING 은 모델이 답을 쓰기 전에 흘린 계획 문장**이고 " +
                                        "content 만 든다 — scope 는 비고 toolEvent 는 null 이다",
                                )
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "USER",
                                        enumValues = AgentChatMessageRole.entries.map {
                                            it.name
                                        },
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
                                *turnFields("data.activeTurn", "지금 도는 턴. 없으면 null 이고 그것이 「아무것도 안 돌고 있다」는 뜻이다"),
                                *turnFields(
                                    "data.lastTurn",
                                    "이 대화의 마지막 턴(확정 여부 무관). 도는 턴이 있으면 activeTurn 과 같은 행을 가리킨다",
                                ),
                                // nullable≠optional — 값이 null 이어도 키는 항상 있으므로 계약은 required 다.
                                fieldWithPath("data.cursor").description(
                                    "스트림에 붙을 때 「여기까지는 이미 안다」로 쓴다. " +
                                        "**activeTurn 이 있으면 그 턴의 시작 경계**이고, 없으면 굳은 마지막 프레임의 번호다 — " +
                                        "도는 턴의 답은 messages 에 아직 없어서 굳은 마지막 번호를 주면 답의 앞부분이 재생에서 사라진다. " +
                                        "**null 이 아니다** — 대화가 조용했으면 0 이고, 그것은 「처음부터 다시」가 " +
                                        "아니라 「받을 백로그가 없다」는 뜻이다. GET /events?after= 에 그대로 넣는다",
                                ).docsField(JsonFieldType.NUMBER, example = 128, format = "int64", minimum = 0),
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
        val claimed = ClaimedApproval(turnId, "배포 게이트를 만들어줘", emptyList(), "linear.create_issue")
        every { toolApprovalResolutionHandler.validateAndClaim(DocsFixtures.MEMBER_ID, chatId, approvalId) } returns
            claimed
        every { relayAgentChatMessageService.relay(any(), any(), any(), any(), any(), any(), any(), any()) } just Runs
        every { eventLog.maxSeq(chatId) } returns 128
        val subscription = mockk<AgentChatEventBuffer.Subscription>(relaxed = true)
        // relaxed 목은 null 을 안 준다 — 안 세우면 꼬리 비우기가 목 프레임을 무한히 받는다.
        every { subscription.poll(any()) } returns null
        every { subscribeAgentChatEventsService(DocsFixtures.MEMBER_ID, chatId, 128) } returns
            AgentChatEventStream(
                subscription,
                listOf(AgentChatEvent(chatId, 129, "token", """{"delta":"만"}""")),
                drainThrough = 129,
                keepOpen = false,
            )
        every { turnExecutor.execute(any()) } answers { firstArg<Runnable>().run() }
        every { subscriptionExecutor.execute(any()) } answers { firstArg<Runnable>().run() }

        val mvcResult = mockMvc.perform(
            post("/v1/agent-chats/{chatId}/approvals/{approvalId}/resolve", chatId, approvalId)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content("""{"decision":"APPROVED"}"""),
        )
            .andExpect(request().asyncStarted())
            .andReturn()

        mockMvc.perform(asyncDispatch(mvcResult))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
            // **답의 나머지 절반이 이 스트림으로 온다.** 번호가 두 스트림에 걸쳐 이어진다.
            .andExpect(content().string(containsString("id:129")))
            .andDo(
                document(
                    identifier = "resolveToolApproval_Success",
                    resourceDetails = agentChatResource(
                        "도구 승인/거절",
                        approvalDescription,
                        "ResolveToolApprovalRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(*approvalPathParameters().toTypedArray()),
                        queryParameters(
                            parameterWithName("after").description(
                                "여기까지는 이미 안다. **이어받기와 같은 뜻이지만 없을 때의 값이 다르다** — " +
                                    "여기는 이 재개가 뗀 자리이고, 그보다 앞을 주면 그 자리로 올라간다. " +
                                    "답의 앞부분은 이 스트림이 안 나른다",
                            ).docsParameter(optional = true, example = 128, format = "int64", minimum = 0),
                        ),
                        requestFields(resolveToolApprovalRequestField()),
                    ),
                ),
            )

        verify(exactly = 1) {
            relayAgentChatMessageService.relay(
                DocsFixtures.MEMBER_ID,
                chatId,
                turnId,
                "배포 게이트를 만들어줘",
                emptyList(),
                approvalId,
                "APPROVED",
                "linear.create_issue",
            )
        }
    }

    @Test
    @WithMockMember
    fun `승인 입력자가 아니면 403을 응답한다`() {
        every { toolApprovalResolutionHandler.validateAndClaim(any(), any(), any()) } throws NotApprovalOwnerException()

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
    fun `없거나 만료된 승인 요청이면 404를 응답한다`() {
        every { toolApprovalResolutionHandler.validateAndClaim(any(), any(), any()) } throws ApprovalNotFoundException()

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

        verify(exactly = 0) { toolApprovalResolutionHandler.validateAndClaim(any(), any(), any()) }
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

    private val eventsDescription =
        "끊긴 스트림을 커서로 이어받는다. after 보다 큰 프레임을 재생한 뒤 도는 턴이 있으면 실시간으로 잇고, " +
            "없으면 밀린 것만 주고 닫는다. 로그가 못 덮는 구간이면 stream_resync 가 먼저 나가고 그 프레임의 id 가 바닥이다. " +
            "Last-Event-ID 헤더는 읽지 않는다."

    @Test
    @WithMockMember
    fun `커서로 이어받는다`() {
        val subscription = mockk<AgentChatEventBuffer.Subscription>(relaxed = true)
        // **relaxed 목은 null 을 안 준다.** 안 세우면 닫기 전 꼬리 비우기가 목 프레임을
        // 무한히 받아 이 검사가 안 끝난다.
        every { subscription.poll(any()) } returns null
        every {
            subscribeAgentChatEventsService(DocsFixtures.MEMBER_ID, chatId, 128)
        } returns AgentChatEventStream(
            subscription,
            listOf(AgentChatEvent(chatId, 129, "token", """{"delta":"지난 "}""")),
            drainThrough = 129,
            // 도는 턴이 없다 — 밀린 것만 주고 닫으므로 스트림이 그 자리에서 끝난다.
            keepOpen = false,
        )
        every { subscriptionExecutor.execute(any()) } answers { firstArg<Runnable>().run() }

        val mvcResult = mockMvc.perform(
            get("/v1/agent-chats/{chatId}/events", chatId)
                .queryParam("after", "128")
                .accept(MediaType.TEXT_EVENT_STREAM),
        )
            .andExpect(request().asyncStarted())
            .andReturn()

        mockMvc.perform(asyncDispatch(mvcResult))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
            // APP-229. 이 헤더가 없으면 nginx가 스트림을 버퍼링한다.
            .andExpect(header().string("X-Accel-Buffering", "no"))
            // **id 줄이 곧 커서다.** 브라우저가 이 값을 다음 after 로 돌려준다.
            .andExpect(content().string(containsString("id:129")))
            .andExpect(content().string(containsString("event:token")))
            .andDo(
                document(
                    identifier = "subscribeAgentChatEvents_Success",
                    resourceDetails = agentChatResource(
                        "이어받기 스트림 (SSE)",
                        eventsDescription,
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        queryParameters(
                            parameterWithName("after").description(
                                "여기까지는 이미 안다. **GET /messages 의 cursor 를 그대로 넣는다** — 히스토리와 " +
                                    "스트림이 같은 좌표계다. 생략하면 0이고 로그에 남은 것을 처음부터 준다",
                                // 문자열이 아니라 정수다. format 이 없으면 생성 클라이언트가
                                // string 을 만들어 히스토리의 cursor(number)를 그대로 못 넣는다.
                            ).docsParameter(optional = true, example = 128, format = "int64", minimum = 0),
                        ),
                    ),
                ),
            )
    }

    /** 헤더를 쓴 뒤에는 상태 코드를 못 낸다 — 남의 대화도 반쯤 열린 SSE 로 답하게 된다. */
    @Test
    @WithMockMember
    fun `남의 대화 이어받기는 스트림을 열기 전에 404 다`() {
        every { subscribeAgentChatEventsService(any(), any(), any()) } throws AgentChatNotFoundException()

        mockMvc.perform(
            // 스트림 실패는 JSON 오류로 내려온다. SSE 소비자(fetch)는 두 타입을 모두 accept한다.
            get("/v1/agent-chats/{chatId}/events", chatId)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "subscribeAgentChatEvents_AgentChatNotFoundException",
                    resourceDetails = agentChatResource(
                        "이어받기 스트림 (SSE)",
                        eventsDescription,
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
    fun `커서가 음수면 400 이다`() {
        mockMvc.perform(
            get("/v1/agent-chats/{chatId}/events", chatId)
                .queryParam("after", "-1")
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andDo(
                document(
                    identifier = "subscribeAgentChatEvents_BadRequest",
                    resourceDetails = agentChatResource(
                        "이어받기 스트림 (SSE)",
                        eventsDescription,
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    /** 구독 거부는 **503 일 뿐 턴은 계속 돈다.** 대신 구독을 반드시 뗀다. */
    @Test
    @WithMockMember
    fun `이어받기 구독 상한을 넘기면 503 이고 구독을 뗀다`() {
        val subscription = mockk<AgentChatEventBuffer.Subscription>(relaxed = true)
        every {
            subscribeAgentChatEventsService(DocsFixtures.MEMBER_ID, chatId, 0)
        } returns AgentChatEventStream(subscription, emptyList(), drainThrough = 0, keepOpen = true)
        every { subscriptionExecutor.execute(any()) } throws TaskRejectedException("full")

        mockMvc.perform(
            get("/v1/agent-chats/{chatId}/events", chatId)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isServiceUnavailable)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_CAPACITY_EXCEEDED"))
            .andDo(
                document(
                    identifier = "subscribeAgentChatEvents_SubscriptionRejected",
                    resourceDetails = agentChatResource(
                        "이어받기 스트림 (SSE)",
                        eventsDescription,
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        // 안 떼면 보관 만료 청소가 이 대화를 영영 건너뛴다.
        verify(exactly = 1) { subscription.close() }
    }

    /**
     * ★ **메시지 전송과 반대다.** 재개할 자리가 없을 때 굳히면 **답을 절반 받은 턴이 죽는다** —
     * 되돌려서 잠시 뒤 다시 누를 수 있게 둔다. 종료 오류가 아니다.
     */
    @Test
    @WithMockMember
    fun `재개할 자리가 없으면 503 이고 승인을 되돌린다`() {
        val claimed = ClaimedApproval(turnId, "배포 게이트를 만들어줘", emptyList(), "linear.create_issue")
        every { toolApprovalResolutionHandler.validateAndClaim(DocsFixtures.MEMBER_ID, chatId, approvalId) } returns
            claimed
        every { toolApprovalResolutionHandler.releaseClaim(approvalId, turnId) } just Runs
        every { eventLog.maxSeq(chatId) } returns 128
        val subscription = mockk<AgentChatEventBuffer.Subscription>(relaxed = true)
        every { subscription.poll(any()) } returns null
        every { subscribeAgentChatEventsService(DocsFixtures.MEMBER_ID, chatId, 128) } returns
            AgentChatEventStream(subscription, emptyList(), drainThrough = 128, keepOpen = true)
        every { turnExecutor.execute(any()) } throws TaskRejectedException("full")

        mockMvc.perform(
            post("/v1/agent-chats/{chatId}/approvals/{approvalId}/resolve", chatId, approvalId)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                .content("""{"decision":"APPROVED"}"""),
        )
            .andExpect(status().isServiceUnavailable)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_CAPACITY_EXCEEDED"))
            .andDo(
                document(
                    identifier = "resolveToolApproval_SubscriptionRejected",
                    resourceDetails = agentChatResource(
                        "도구 승인/거절",
                        approvalDescription,
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId),
                            tsidParameter("approvalId", "승인 요청의 13자리 TSID", approvalId),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        // **승인을 다시 누를 수 있는 상태로 남긴다.** 구독도 뗀다.
        verify(exactly = 1) { toolApprovalResolutionHandler.releaseClaim(approvalId, turnId) }
        verify(exactly = 1) { subscription.close() }
    }

    /**
     * ★ **재개 커서를 승인 종료 프레임 뒤로 올린다.** 승인 대기 중 새로고침한 화면의 커서는
     * 그 턴의 `startSeq` 라 승인 카드보다 **앞**이다. 그대로 구독하면 재생에 그 카드가 섞이고,
     * 카드는 스트림을 닫는 프레임이라 **재개 프레임을 읽기도 전에 이 응답이 끝난다** —
     * ai 재개는 도는데 사용자는 옛 카드까지만 받는다.
     */
    @Test
    @WithMockMember
    fun `낡은 커서를 줘도 재개 자리로 올라간다`() {
        val claimed = ClaimedApproval(turnId, "배포 게이트를 만들어줘", emptyList(), "linear.create_issue")
        every { toolApprovalResolutionHandler.validateAndClaim(DocsFixtures.MEMBER_ID, chatId, approvalId) } returns
            claimed
        every { relayAgentChatMessageService.relay(any(), any(), any(), any(), any(), any(), any(), any()) } just Runs
        // 승인 카드가 128 번이고 화면이 준 커서는 그보다 앞인 100 이다.
        every { eventLog.maxSeq(chatId) } returns 128
        val subscription = mockk<AgentChatEventBuffer.Subscription>(relaxed = true)
        every { subscription.poll(any()) } returns null
        every { subscribeAgentChatEventsService(DocsFixtures.MEMBER_ID, chatId, 128) } returns
            AgentChatEventStream(subscription, emptyList(), drainThrough = 128, keepOpen = false)
        every { turnExecutor.execute(any()) } answers { firstArg<Runnable>().run() }
        every { subscriptionExecutor.execute(any()) } answers { firstArg<Runnable>().run() }

        val mvcResult = mockMvc.perform(
            post("/v1/agent-chats/{chatId}/approvals/{approvalId}/resolve", chatId, approvalId)
                .queryParam("after", "100")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content("""{"decision":"APPROVED"}"""),
        )
            .andExpect(request().asyncStarted())
            .andReturn()

        mockMvc.perform(asyncDispatch(mvcResult)).andExpect(status().isOk)

        // 100 이 아니라 128 로 구독한다 — 그래야 옛 승인 카드가 재생에 안 섞인다.
        verify(exactly = 1) { subscribeAgentChatEventsService(DocsFixtures.MEMBER_ID, chatId, 128) }
        verify(exactly = 0) { subscribeAgentChatEventsService(DocsFixtures.MEMBER_ID, chatId, 100) }
    }

    private val chatsDescription =
        "그 워크스페이스의 **내** 대화 목록. updatedAt 내림차순 최근 50개이고, 첫 번째가 마지막으로 쓴 대화다. " +
            "**대화는 개인 것이라** 같은 워크스페이스의 남의 대화는 안 나온다. " +
            "runningTurn 은 살아 있는 턴이고 없으면 null 이다 — **본문도 대기 중인 승인도 안 나른다.**"

    @Test
    @WithMockMember
    fun `대화 목록을 조회한다`() {
        every { getAgentChatsService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID) } returns listOf(
            AgentChatSummary(
                chatId,
                "배포 게이트를 만들어줘",
                Instant.parse("2026-07-22T00:00:02Z"),
                RunningTurn(turnId, AgentChatTurnStatus.WAITING_APPROVAL),
            ),
            AgentChatSummary(
                "0K9GVJT2C4Q9Z",
                "새 대화",
                Instant.parse("2026-07-21T00:00:00Z"),
                null,
            ),
        )

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/agent-chats", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.chats[0].chatId").value(chatId))
            // **승인 대기도 「도는 턴」이다** — 이 자리의 질문은 「배지를 붙일까」다.
            .andExpect(jsonPath("$.data.chats[0].runningTurn.status").value("WAITING_APPROVAL"))
            .andExpect(jsonPath("$.data.chats[1].runningTurn").value(nullValue()))
            // title 은 절대 null 이 아니다.
            .andExpect(jsonPath("$.data.chats[1].title").value("새 대화"))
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
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.chats").description("최근 50개. updatedAt 내림차순")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.chats[].chatId", "대화의 13자리 TSID", chatId),
                                fieldWithPath("data.chats[].title").description(
                                    "대화 제목. **절대 null 이 아니다** — 빈 값이면 「새 대화」다",
                                ).docsField(JsonFieldType.STRING, example = "배포 게이트를 만들어줘"),
                                instantField("data.chats[].updatedAt", "마지막 활동 시각"),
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
    fun `워크스페이스 멤버가 아니면 목록이 404 다`() {
        every { getAgentChatsService(any(), any()) } throws WorkspaceNotFoundException()

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/agent-chats", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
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
