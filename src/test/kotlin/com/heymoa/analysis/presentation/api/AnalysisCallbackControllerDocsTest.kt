package com.heymoa.analysis.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.analysis.application.PersistAnalysisResultService
import com.heymoa.common.presentation.api.security.InternalTokenAuthenticationFilter
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.tsidParameter
import com.ninjasquad.springmockk.MockkBean
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.slot
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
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
        val captured = slot<com.heymoa.analysis.presentation.api.dto.AnalysisCallbackRequest>()
        every { service(DocsFixtures.ANALYSIS_ID, capture(captured)) } just Runs

        val body = """
            {"status":"SUCCEEDED","analysisId":"${DocsFixtures.ANALYSIS_ID}","sections":[
              {"kind":"OVERVIEW","items":[
                {"content":"결제 실패율이 3%로 올랐다","evidence":["${DocsFixtures.SEGMENT_ID}"],
                 "sourceCandidates":[{"candidateId":"0K9GVJT2C4Q2B","revision":9}]}]},
              {"kind":"ACTION_ITEM","items":[{"content":"이번 주 안에 원인을 좁힌다","evidence":[]}]},
              {"kind":"DECISION","items":[]}]}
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
                            fieldWithPath("analysisId").type(JsonFieldType.STRING)
                                .description("분석 Job을 특정하는 것은 경로 변수다. 이 필드는 읽지 않고 대조용으로만 온다"),
                            fieldWithPath("sections").type(JsonFieldType.ARRAY)
                                .description("OVERVIEW · ACTION_ITEM · DECISION 세 섹션. 뽑을 것이 없어도 빠지지 않는다"),
                            fieldWithPath("sections[].kind").type(JsonFieldType.STRING)
                                .description("항목 종류 (OVERVIEW · ACTION_ITEM · DECISION)"),
                            fieldWithPath("sections[].items").type(JsonFieldType.ARRAY)
                                .description("그 섹션의 항목. 뽑을 것이 없었으면 빈 배열"),
                            fieldWithPath("sections[].items[].content").type(JsonFieldType.STRING)
                                .description("항목 본문 한 줄"),
                            fieldWithPath("sections[].items[].evidence").type(JsonFieldType.ARRAY)
                                .description("이 항목이 나온 전사 세그먼트 id. 최대 3개, 못 찾았으면 빈 배열"),
                            fieldWithPath("sections[].items[].sourceCandidates").type(JsonFieldType.ARRAY)
                                .description("요청 원장에서 채택한 후보 revision. 생략 또는 빈 배열 가능").optional(),
                            fieldWithPath("sections[].items[].sourceCandidates[].candidateId")
                                .type(JsonFieldType.STRING).description("채택 후보 TSID").optional(),
                            fieldWithPath("sections[].items[].sourceCandidates[].revision")
                                .type(JsonFieldType.NUMBER).description("채택 후보 revision").optional(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { service(DocsFixtures.ANALYSIS_ID, any()) }
        assertThat(jacksonObjectMapper().writeValueAsString(captured.captured))
            .contains("\"sourceCandidates\":[{\"candidateId\":\"0K9GVJT2C4Q2B\",\"revision\":9}]")
    }

    @Test
    fun `실패 callback을 수신한다`() {
        every { service(DocsFixtures.ANALYSIS_ID, any()) } just Runs

        val body = """
            {"status":"FAILED","analysisId":"${DocsFixtures.ANALYSIS_ID}","error":{"code":"TIMEOUT","message":"시간 초과"}}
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
                            fieldWithPath("analysisId").type(JsonFieldType.STRING)
                                .description("분석 Job을 특정하는 것은 경로 변수다. 이 필드는 읽지 않고 대조용으로만 온다"),
                            fieldWithPath("error.code").type(JsonFieldType.STRING).description("기계 판독용 에러 코드"),
                            fieldWithPath("error.message").type(JsonFieldType.STRING).description("에러 메시지"),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `후보 revision이 1보다 작으면 callback을 거절한다`() {
        val body = """
            {"status":"SUCCEEDED","analysisId":"${DocsFixtures.ANALYSIS_ID}","sections":[{"kind":"OVERVIEW","items":[
              {"content":"잘못된 후보 revision","sourceCandidates":[
                {"candidateId":"0K9GVJT2C4Q2B","revision":0}]}]}]}
        """.trimIndent()

        mockMvc.perform(
            post("/internal/v1/callbacks/analyses/{analysisId}", DocsFixtures.ANALYSIS_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body),
        ).andExpect(status().isBadRequest)

        verify(exactly = 0) { service(any(), any()) }
    }

    companion object {
        /** application-test.yml의 internal-api.token — 필터가 실제로 대조한다. */
        private const val INTERNAL_TOKEN = "test-internal-token"
    }
}
