package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.project.application.GetProjectAnalysisRequestBodyService
import com.heymoa.project.application.exception.ProjectAnalysisRequestNotFoundException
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

class InternalProjectAnalysisControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var service: GetProjectAnalysisRequestBodyService

    @Test
    fun `보관한 요청 본문을 그대로 돌려준다`() {
        val body = """
            {"requestId":"${DocsFixtures.ANALYSIS_ID}","purpose":"CONCEPT_SUMMARY",
             "callbackUrl":"http://server:8080/internal/v1/callbacks/project-analyses/${DocsFixtures.ANALYSIS_ID}",
             "inputs":{"project":{"projectId":"${DocsFixtures.PROJECT_ID}","items":[]}}}
        """.trimIndent()
        every { service(DocsFixtures.ANALYSIS_ID) } returns body

        mockMvc.perform(
            get("/internal/v1/project-analyses/{requestId}", DocsFixtures.ANALYSIS_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(content().string(body))
            .andDo(
                document(
                    identifier = "getProjectAnalysisRequestBody_Success",
                    resourceDetails = internalResource("ProjectAnalysisRequestBody"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("requestId", "보관한 요청 식별자", DocsFixtures.ANALYSIS_ID)),
                        responseFields(
                            tsidField("requestId", "요청 식별자", DocsFixtures.ANALYSIS_ID),
                            fieldWithPath("purpose").description("분석 목적. 지금은 CONCEPT_SUMMARY 하나입니다")
                                .type(JsonFieldType.STRING),
                            fieldWithPath("callbackUrl").description("종결 결과를 보낼 주소").type(JsonFieldType.STRING),
                            subsectionWithPath("inputs")
                                .description("프로젝트 원본. 보관 시점에 굳은 값이고 다시 읽어도 같습니다")
                                .type(JsonFieldType.OBJECT),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `요청이 없거나 밀렸으면 404다`() {
        every { service(DocsFixtures.ANALYSIS_ID) } throws ProjectAnalysisRequestNotFoundException()

        mockMvc.perform(
            get("/internal/v1/project-analyses/{requestId}", DocsFixtures.ANALYSIS_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("PROJECT_ANALYSIS_REQUEST_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getProjectAnalysisRequestBody_ProjectAnalysisRequestNotFoundException",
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
        .summary("AI 내부 — 프로젝트 분석 요청 본문")
        .description(
            "큐(heymoa-project-analysis)에서 요청 ID 를 받은 heymoa-ai 가 본문을 되받는다. 예전에 server 가 " +
                "POST 로 보내던 본문과 한 글자도 다르지 않다. 봉투로 감싸지 않는다. 요청이나 그 프로젝트가 지워졌거나, " +
                "같은 프로젝트·같은 목적의 새 요청에 밀렸으면 404(PROJECT_ANALYSIS_REQUEST_NOT_FOUND)이고 ai 는 " +
                "메시지를 버린다. X-Internal-Token 필요.",
        )
        .responseSchema(Schema(responseSchema))

    companion object {
        private const val TOKEN_HEADER = "X-Internal-Token"
        private const val INTERNAL_TOKEN = "test-internal-token"
    }
}
