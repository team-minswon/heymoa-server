package com.heymoa.eventstream.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.eventstream.application.exception.EventStreamCapacityExceededException
import com.heymoa.eventstream.application.exception.EventStreamConnectionLimitExceededException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.restdocs.headers.HeaderDocumentation.headerWithName
import org.springframework.restdocs.headers.HeaderDocumentation.responseHeaders
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter

class EventStreamControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var registry: EventStreamRegistry

    private val workspaceId = "0K9GVJT2C4Q2A"
    private val noteId = "0K9GVJT2C4Q3B"
    private val connectionId = "0K9GVJT2C4Q4C"

    // 같은 operation의 모든 테스트에서 동일해야 한다.
    private val eventsDescription =
        "사용자 단위 이벤트 스트림(SSE). 무엇이 바뀌었는지만 알리고 값은 싣지 않는다 — 받은 쪽이 해당 REST 를 다시 읽는다. " +
            "구독 등록이 끝난 뒤 ready {v, connectionId, serverTime, maxAgeSec} 가 먼저 오고, 그 뒤에 커밋된 변경은 힌트로 온다. " +
            "힌트: note.changed {workspaceId, noteId, aspects[meeting|analysis]}(워크스페이스 멤버), " +
            "notes.changed {workspaceId, projectId?}(워크스페이스 멤버, projectId 가 없으면 워크스페이스 전체 목록), " +
            "chats.changed {workspaceId}(그 사용자), notifications.changed {}(그 사용자), " +
            "membership.changed {workspaceId}(그 사용자 — 추방된 워크스페이스의 것도 온다), " +
            "resync {reason}(서버가 유실을 알 때 소유 쿼리 전체를 다시 읽는다), " +
            "degraded {reason}(구독 상실 등 — 원래 간격의 폴링으로 돌아간다. 이어서 닫힐 수 있다). " +
            "모르는 이벤트 이름과 필드는 무시한다. id 줄과 Last-Event-ID·재생은 없다. 하트비트는 주석 `: keepalive` 15초 안팎. " +
            "서버가 min(약 25분 ± 지터, 인증 토큰 만료) 또는 배포 드레인에서 정상 종료하면 곧바로 다시 붙는다. " +
            "허용 워크스페이스는 연결 중에도 30~60초마다 다시 확인해 보내기 전에 거르고, " +
            "membership.changed 때 곧바로 다시 계산한다. " +
            "꺼진 서버는 404 다 — 재시도를 멈추고 지금 간격의 폴링을 유지한다. 이벤트 계약은 asyncapi-web-server.yml."

    @Test
    @WithMockMember
    fun `ready 다음에 바뀐 노트를 알린다`() {
        every { registry.open(DocsFixtures.MEMBER_ID, any(), any()) } answers {
            // 레지스트리는 가상 스레드에서 보낸다. 이 검사가 보는 것은 선에 나가는 모양이다
            thirdArg<SseEmitter>().apply {
                send(
                    SseEmitter.event().name("ready").data(
                        mapOf(
                            "v" to 1,
                            "connectionId" to connectionId,
                            "serverTime" to "2026-10-22T01:00:00Z",
                            "maxAgeSec" to 1500,
                        ),
                        MediaType.APPLICATION_JSON,
                    ),
                )
                send(
                    SseEmitter.event().name("note.changed").data(
                        mapOf("workspaceId" to workspaceId, "noteId" to noteId, "aspects" to listOf("analysis")),
                        MediaType.APPLICATION_JSON,
                    ),
                )
                complete()
            }
            mockk(relaxed = true)
        }

        val mvcResult = mockMvc.perform(get("/v1/events").accept(MediaType.TEXT_EVENT_STREAM))
            .andExpect(request().asyncStarted())
            .andReturn()

        mockMvc.perform(asyncDispatch(mvcResult))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
            // 이 헤더가 없으면 프록시가 스트림을 버퍼링해 힌트가 늦게 몰려 온다
            .andExpect(header().string("X-Accel-Buffering", "no"))
            .andExpect(content().string(containsString("event:ready")))
            .andExpect(content().string(containsString("event:note.changed")))
            .andExpect(content().string(not(containsString("id:"))))
            .andDo(document(identifier = "subscribeUserEvents_Success", resourceDetails = eventsResource()))

        verify(exactly = 1) { registry.open(DocsFixtures.MEMBER_ID, any(), any()) }
    }

    /** 헤더를 쓴 뒤에는 상태 코드를 못 낸다 — 상한은 스트림을 열기 전에 본다. */
    @Test
    @WithMockMember
    fun `인스턴스 상한을 넘으면 Retry-After 와 함께 503 이다`() {
        every { registry.open(any(), any(), any()) } throws EventStreamCapacityExceededException(30)

        mockMvc.perform(get("/v1/events").accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON))
            .andExpect(status().isServiceUnavailable)
            .andExpect(header().string(HttpHeaders.RETRY_AFTER, "30"))
            .andExpect(jsonPath("$.error.code").value("EVENT_STREAM_CAPACITY_EXCEEDED"))
            .andDo(
                document(
                    identifier = "subscribeUserEvents_EventStreamCapacityExceededException",
                    resourceDetails = eventsResource("AppErrorResponse"),
                    snippets = arrayOf(
                        responseHeaders(headerWithName(HttpHeaders.RETRY_AFTER).description("다시 붙기 전 기다릴 초")),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    /** 기존 연결을 밀어내지 않는다. 거절된 탭은 지금 간격의 폴링으로 돈다. */
    @Test
    @WithMockMember
    fun `사용자당 상한을 넘는 새 연결은 429 다`() {
        every { registry.open(any(), any(), any()) } throws EventStreamConnectionLimitExceededException()

        mockMvc.perform(get("/v1/events").accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON))
            .andExpect(status().isTooManyRequests)
            .andExpect(jsonPath("$.error.code").value("EVENT_STREAM_CONNECTION_LIMIT_EXCEEDED"))
            .andDo(
                document(
                    identifier = "subscribeUserEvents_EventStreamConnectionLimitExceededException",
                    resourceDetails = eventsResource("AppErrorResponse"),
                    snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
                ),
            )
    }

    private fun eventsResource(responseSchema: String? = null) = resourceDetails()
        .tag("Events")
        .summary("사용자 이벤트 스트림 (SSE)")
        .description(eventsDescription)
        .apply { responseSchema?.let { responseSchema(Schema(it)) } }
}
