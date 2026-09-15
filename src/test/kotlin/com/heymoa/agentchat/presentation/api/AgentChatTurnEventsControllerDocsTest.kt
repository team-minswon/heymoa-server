package com.heymoa.agentchat.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.application.AgentChatTurnStreamAccessHandler
import com.heymoa.agentchat.application.SettleAgentChatTurnHandler
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.application.exception.AgentChatStreamGoneException
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.tsidParameter
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import org.springframework.http.MediaType
import org.springframework.restdocs.headers.HeaderDocumentation.headerWithName
import org.springframework.restdocs.headers.HeaderDocumentation.requestHeaders
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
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

@WebMvcTest(AgentChatTurnEventsController::class)
@Import(AgentChatStreamPump::class)
class AgentChatTurnEventsControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var streamAccessHandler: AgentChatTurnStreamAccessHandler

    @MockkBean
    private lateinit var reader: AgentChatStreamReader

    @MockkBean
    private lateinit var settleAgentChatTurnHandler: SettleAgentChatTurnHandler

    /** 펌프가 조용할 때 「굳었나」를 묻는 자리. 여기서는 늘 「못 찾았다」 = 「아직 돈다」다. */
    @MockkBean(relaxed = true)
    private lateinit var turnRepository: AgentChatTurnRepository

    @MockkBean(name = "agentChatSubscriptionExecutor")
    private lateinit var subscriptionExecutor: TaskExecutor

    private val chatId = "0K9GVJT2C4Q2A"
    private val turnId = "0K9GVJT2C4Q3B"
    private val cursor = "1735689600000-0"

    // 같은 operation의 모든 테스트에서 동일해야 한다.
    private val eventsDescription =
        "턴 하나의 프레임을 나르는 SSE. POST /messages 나 POST …/resolve 의 202 가 준 turnId 로 붙는다. " +
            "after 보다 뒤의 프레임부터 순서대로 오고 id 줄이 entry id 다 — 재접속할 때 마지막으로 본 id 를 after 로 돌려준다. " +
            "Last-Event-ID 헤더도 같은 뜻이고 둘 다 있으면 after 다. " +
            "종료 프레임(message_end · turn_failed · turn_cancelled · tool_approval_request) 뒤에 닫힌다. " +
            "error 는 닫지 않고 뒤따르는 turn_failed 에서 닫는다. 하트비트는 주석 `: keepalive` 10초, 절대 상한 30분. " +
            "턴이 아직 안 시작해 스트림이 없어도 200 으로 열고 기다린다. " +
            "턴은 끝났는데 스트림이 TTL 로 사라졌으면 410 — GET /messages 를 다시 읽는다. " +
            "이벤트 계약은 asyncapi-web-server.yml."

    private fun turn(): AgentChatTurn = mockk<AgentChatTurn>().also {
        every { it.id } returns turnId
        every { it.chatId } returns chatId
    }

    @Test
    @WithMockMember
    fun `턴 스트림을 커서로 이어받는다`() {
        every { streamAccessHandler.require(DocsFixtures.MEMBER_ID, chatId, turnId) } returns turn()
        every { reader.range(turnId, cursor, any()) } returns listOf(
            StreamFrame("1735689600001-0", "token", """{"delta":"안"}"""),
            StreamFrame("1735689600002-0", "message_end", """{"messageId":"m1","content":"안녕하세요"}"""),
        )
        every { settleAgentChatTurnHandler.settle(chatId, turnId) } returns true
        // 그 자리에서 돌린다 — 이 검사가 보는 것은 선에 나가는 프레임이지 스레드가 아니다.
        every { subscriptionExecutor.execute(any()) } answers { firstArg<Runnable>().run() }

        val mvcResult = mockMvc.perform(
            get("/v1/agent-chats/{chatId}/turns/{turnId}/events", chatId, turnId)
                .queryParam("after", cursor)
                .header("Last-Event-ID", cursor)
                .accept(MediaType.TEXT_EVENT_STREAM),
        )
            .andExpect(request().asyncStarted())
            .andReturn()

        mockMvc.perform(asyncDispatch(mvcResult))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
            // APP-229. 이 헤더가 없으면 nginx가 스트림을 버퍼링해 토큰이 통째로 도착한다.
            .andExpect(header().string("X-Accel-Buffering", "no"))
            .andExpect(header().string("Cache-Control", containsString("no-store")))
            .andExpect(content().string(containsString("id:1735689600001-0")))
            .andExpect(content().string(containsString("event:token")))
            .andExpect(content().string(containsString("event:message_end")))
            .andDo(
                document(
                    identifier = "subscribeAgentChatTurnEvents_Success",
                    resourceDetails = eventsResource(),
                    snippets = arrayOf(
                        pathParameters(*turnPathParameters().toTypedArray()),
                        queryParameters(
                            parameterWithName("after").description(
                                "여기까지는 이미 안다. 재접속이면 마지막으로 받은 id, 새로고침이면 GET /messages 의 cursor. " +
                                    "생략하면 처음부터. 불투명한 문자열이라 크기 비교를 하지 않는다",
                            ).docsParameter(optional = true, example = cursor),
                        ),
                        requestHeaders(
                            headerWithName("Last-Event-ID").optional()
                                .description("after 와 같은 뜻. 둘 다 있으면 after 가 이긴다"),
                        ),
                    ),
                ),
            )

        // 정산이 전송보다 먼저다 — web 은 message_end 를 받자마자 히스토리를 다시 읽는다.
        verify(exactly = 1) { settleAgentChatTurnHandler.settle(chatId, turnId) }
    }

    /** 헤더를 쓴 뒤에는 상태 코드를 못 낸다 — 남의 대화도 반쯤 열린 SSE 로 답하게 된다. */
    @Test
    @WithMockMember
    fun `남의 대화의 스트림은 열기 전에 404 다`() {
        every { streamAccessHandler.require(any(), any(), any()) } throws AgentChatNotFoundException()

        mockMvc.perform(
            get("/v1/agent-chats/{chatId}/turns/{turnId}/events", chatId, turnId)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "subscribeAgentChatTurnEvents_AgentChatNotFoundException",
                    resourceDetails = eventsResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(*turnPathParameters().toTypedArray()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `그 대화의 턴이 아니면 404 이고 대화 없음과 코드가 다르다`() {
        every { streamAccessHandler.require(any(), any(), any()) } throws AgentChatTurnNotFoundException()

        mockMvc.perform(
            get("/v1/agent-chats/{chatId}/turns/{turnId}/events", chatId, turnId)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_TURN_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "subscribeAgentChatTurnEvents_AgentChatTurnNotFoundException",
                    resourceDetails = eventsResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(*turnPathParameters().toTypedArray()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    /** 턴은 끝났고 스트림은 TTL 로 사라졌다. 답은 이미 히스토리에 있다. */
    @Test
    @WithMockMember
    fun `턴이 끝났는데 스트림이 없으면 410 이다`() {
        every { streamAccessHandler.require(any(), any(), any()) } throws AgentChatStreamGoneException()

        mockMvc.perform(
            get("/v1/agent-chats/{chatId}/turns/{turnId}/events", chatId, turnId)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isGone)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_STREAM_GONE"))
            .andDo(
                document(
                    identifier = "subscribeAgentChatTurnEvents_AgentChatStreamGoneException",
                    resourceDetails = eventsResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(*turnPathParameters().toTypedArray()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    /** 여기서 거부되는 것은 연결이다. 턴은 계속 돌고, 다시 붙으면 이어받는다. */
    @Test
    @WithMockMember
    fun `구독 상한을 넘기면 503 이다`() {
        every { streamAccessHandler.require(any(), any(), any()) } returns turn()
        every { subscriptionExecutor.execute(any()) } throws TaskRejectedException("full")

        mockMvc.perform(
            get("/v1/agent-chats/{chatId}/turns/{turnId}/events", chatId, turnId)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isServiceUnavailable)
            .andExpect(jsonPath("$.error.code").value("AGENT_CHAT_CAPACITY_EXCEEDED"))
            .andDo(
                document(
                    identifier = "subscribeAgentChatTurnEvents_AgentChatSubscriptionRejectedException",
                    resourceDetails = eventsResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(*turnPathParameters().toTypedArray()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun turnPathParameters() = listOf(
        tsidParameter("chatId", "채팅 세션의 13자리 TSID", chatId),
        tsidParameter("turnId", "턴의 13자리 TSID", turnId),
    )

    private fun eventsResource(responseSchema: String? = null) = resourceDetails()
        .tag("AgentChat")
        .summary("턴 스트림 (SSE)")
        .description(eventsDescription)
        .apply { responseSchema?.let { responseSchema(Schema(it)) } }
}
