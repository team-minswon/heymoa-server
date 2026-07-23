package com.heymoa.analysis.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.analysis.application.PersistAnalysisResultService
import com.heymoa.common.presentation.api.security.InternalTokenAuthenticationFilter
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.tsidParameter
import com.ninjasquad.springmockk.MockkBean
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(AnalysisCallbackController::class)
class AnalysisCallbackControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var service: PersistAnalysisResultService

    @Test
    fun `성공 callback을 수신한다`() {
        every { service(DocsFixtures.ANALYSIS_ID, any()) } just Runs

        val body = """
            {"status":"SUCCEEDED","overview":"# 개요","actionItems":"- 액션","insights":"- 인사이트"}
        """.trimIndent()

        mockMvc.perform(
            post("/internal/v1/callbacks/analyses/{analysisId}", DocsFixtures.ANALYSIS_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body),
        )
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "analysisCallback_Succeeded",
                    resourceDetails = resourceDetails()
                        .tag("AnalysisCallback")
                        .summary("분석 결과 callback")
                        .description("heymoa-ai가 분석 완료 또는 실패 결과를 status로 구분해 전송한다.")
                        .requestSchema(Schema("AnalysisResultCallback")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("analysisId", "분석 잡의 13자리 TSID", DocsFixtures.ANALYSIS_ID)),
                        requestFields(
                            fieldWithPath("status").type(JsonFieldType.STRING).description("SUCCEEDED"),
                            fieldWithPath("overview").type(JsonFieldType.STRING).description("회의 개요 (markdown)"),
                            fieldWithPath(
                                "actionItems",
                            ).type(JsonFieldType.STRING).description("action item 목록 (markdown)"),
                            fieldWithPath("insights").type(JsonFieldType.STRING).description("insight 목록 (markdown)"),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { service(DocsFixtures.ANALYSIS_ID, any()) }
    }

    @Test
    fun `실패 callback을 수신한다`() {
        every { service(DocsFixtures.ANALYSIS_ID, any()) } just Runs

        val body = """
            {"status":"FAILED","error":{"code":"TIMEOUT","message":"시간 초과"}}
        """.trimIndent()

        mockMvc.perform(
            post("/internal/v1/callbacks/analyses/{analysisId}", DocsFixtures.ANALYSIS_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body),
        )
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "analysisCallback_Failed",
                    resourceDetails = resourceDetails()
                        .tag("AnalysisCallback")
                        .summary("분석 결과 callback")
                        .description("heymoa-ai가 분석 완료 또는 실패 결과를 status로 구분해 전송한다.")
                        .requestSchema(Schema("AnalysisResultCallback")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("analysisId", "분석 잡의 13자리 TSID", DocsFixtures.ANALYSIS_ID)),
                        requestFields(
                            fieldWithPath("status").type(JsonFieldType.STRING).description("FAILED"),
                            fieldWithPath("error.code").type(JsonFieldType.STRING).description("기계 판독용 에러 코드"),
                            fieldWithPath("error.message").type(JsonFieldType.STRING).description("에러 메시지"),
                        ),
                    ),
                ),
            )
    }

    companion object {
        /** application-test.yml의 internal-api.token — 필터가 실제로 대조한다. */
        private const val INTERNAL_TOKEN = "test-internal-token"
    }
}
