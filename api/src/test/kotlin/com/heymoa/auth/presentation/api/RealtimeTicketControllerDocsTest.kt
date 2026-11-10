package com.heymoa.auth.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.auth.application.RealtimeTicketPort
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class RealtimeTicketControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var realtimeTicketPort: RealtimeTicketPort

    @Test
    @WithMockMember
    fun `실시간 소켓 연결 티켓을 발급한다`() {
        every { realtimeTicketPort.issue(DocsFixtures.MEMBER_ID) } returns
            RealtimeTicketPort.RealtimeTicket(TICKET, DocsFixtures.OCCURRED_AT)

        mockMvc.perform(post("/v1/realtime/tickets").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.ticket").value(TICKET))
            .andDo(
                document(
                    identifier = "issueRealtimeTicket_Success",
                    resourceDetails = resourceDetails()
                        .tag("Realtime")
                        .summary("실시간 소켓 연결 티켓 발급")
                        .description(
                            "`/ws/transcriptions` 에 붙기 직전에 받아 `?ticket=` 쿼리로 붙인다(APP-1546). 수명 30초, " +
                                "저장하지 않는다. 쿠키가 없거나 만료면 401 이라 기존 갱신 경로를 탄다.",
                        )
                        .responseSchema(Schema("RealtimeTicketResponse")),
                    snippets = arrayOf(
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.ticket").description("연결 티켓(JWT). 핸드셰이크 주소의 ticket 쿼리 값")
                                    .docsField(JsonFieldType.STRING),
                                instantField("data.expiresAt", "티켓 만료 시각"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    private companion object {
        const val TICKET = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ1MSIsImF1ZCI6IndzIn0.c2lnbmF0dXJl"
    }
}
