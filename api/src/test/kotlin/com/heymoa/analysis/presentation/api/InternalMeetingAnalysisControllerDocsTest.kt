package com.heymoa.analysis.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.analysis.application.GetMeetingAnalysisRequestBodyService
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.payload.PayloadDocumentation.subsectionWithPath
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class InternalMeetingAnalysisControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var service: GetMeetingAnalysisRequestBodyService

    @Test
    fun `보관한 요청 본문을 그대로 돌려준다`() {
        val body = """
            {"requestId":"${DocsFixtures.ANALYSIS_ID}","workspaceId":"${DocsFixtures.WORKSPACE_ID}",
             "requestedBy":"${DocsFixtures.MEMBER_ID}","requestedRegions":["RELATIONS","EVALUATION","SUMMARY"],
             "callbackUrl":"http://server:8080/internal/v1/callbacks/meeting-analyses/${DocsFixtures.ANALYSIS_ID}",
             "inputs":{"noteId":"${DocsFixtures.NOTE_ID}","projectId":"${DocsFixtures.PROJECT_ID}","utterances":[]}}
        """.trimIndent()
        every { service(DocsFixtures.ANALYSIS_ID) } returns body

        mockMvc.perform(
            get("/internal/v1/meeting-analyses/{requestId}", DocsFixtures.ANALYSIS_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(content().string(body))
            .andDo(
                document(
                    identifier = "getMeetingAnalysisRequestBody_Success",
                    resourceDetails = internalResource("MeetingAnalysisRequestBody"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("requestId", "보관한 요청 식별자", DocsFixtures.ANALYSIS_ID)),
                        responseFields(
                            tsidField("requestId", "요청 식별자", DocsFixtures.ANALYSIS_ID),
                            tsidField("workspaceId", "권한 문맥의 워크스페이스", DocsFixtures.WORKSPACE_ID),
                            tsidField("requestedBy", "권한 문맥의 요청자", DocsFixtures.MEMBER_ID),
                            fieldWithPath("requestedRegions").description("요청 영역").type(JsonFieldType.ARRAY),
                            fieldWithPath("callbackUrl").description("종결 결과를 보낼 주소").type(JsonFieldType.STRING),
                            subsectionWithPath("inputs")
                                .description("회의 원본. 보관 시점에 굳은 값이고 다시 읽어도 같습니다")
                                .type(JsonFieldType.OBJECT),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `요청이 없거나 밀렸거나 상한을 넘겼으면 404다`() {
        every { service(DocsFixtures.ANALYSIS_ID) } throws MeetingAnalysisRequestNotFoundException()

        mockMvc.perform(
            get("/internal/v1/meeting-analyses/{requestId}", DocsFixtures.ANALYSIS_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("MEETING_ANALYSIS_REQUEST_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getMeetingAnalysisRequestBody_MeetingAnalysisRequestNotFoundException",
                    resourceDetails = internalResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("requestId", "보관한 요청 식별자", DocsFixtures.ANALYSIS_ID)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun internalResource(responseSchema: String) = resourceDetails()
        .tag("AnalysisCallback")
        .summary("AI 내부 — 회의 분석 요청 본문")
        .description(
            "큐(heymoa-meeting-analysis)에서 요청 ID 를 받은 heymoa-ai 가 본문을 되받는다. 예전에 server 가 " +
                "POST 로 보내던 본문과 한 글자도 다르지 않다. 봉투로 감싸지 않는다. 요청이나 그 노트가 지워졌거나, 같은 노트의 " +
                "현재 분석 주기보다 이전이거나 모든 요청 영역이 새 요청으로 대체됐거나, analysis.request-timeout 을 " +
                "넘겼으면 404 이고 ai 는 메시지를 버린다. 일부 영역만 대체되고 유효한 영역이 남으면 원문을 그대로 준다. " +
                "흐름 상태가 분석 실패로 보는 요청은 돌리지 않는다. X-Internal-Token 필요.",
        )
        .responseSchema(Schema(responseSchema))

    companion object {
        private const val TOKEN_HEADER = "X-Internal-Token"
        private const val INTERNAL_TOKEN = "test-internal-token"
    }
}
