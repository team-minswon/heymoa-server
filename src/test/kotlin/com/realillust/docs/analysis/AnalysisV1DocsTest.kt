package com.realillust.docs.analysis

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceDocumentation.headerWithName
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema
import com.fasterxml.jackson.databind.node.ObjectNode
import com.realillust.analysis.application.dto.AnalysisReceiptResult
import com.realillust.analysis.application.exception.QuotaExceededException
import com.realillust.common.presentation.api.response.AppErrorType
import com.realillust.docs.support.AbstractDocsTest
import com.realillust.docs.support.dsl.appErrorFields
import com.realillust.docs.support.dsl.appSuccessFields
import com.realillust.docs.support.dsl.objectField
import com.realillust.docs.support.dsl.stringField
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class AnalysisV1DocsTest : AbstractDocsTest() {

    @Test
    fun `analysis 생성 성공 응답을 문서화한다`() {
        every { analysisReceiptService(any()) } returns AnalysisReceiptResult(
            analysisId = "0197be67-89ab-7cde-b012-3456789abcde",
            status = "QUEUED",
        )

        mockMvc.perform(
            postJson(
                path = "/v1/analyses",
                body = analysisCreateRequestPayload(),
            )
                .header(HttpHeaders.AUTHORIZATION, "Bearer ria_test_key")
                .header("Idempotency-Key", "550e8400-e29b-41d4-a716-446655440000")
                .with(apiKeyAuthentication()),
        )
            .andExpect(status().isAccepted)
            .andDo(
                document(
                    "analysis-create-success",
                    ResourceSnippetParameters.builder()
                        .tag("Analysis")
                        .summary("analysis 생성")
                        .description("analysis 생성 요청을 접수하고 비동기 처리 대기 상태로 전환합니다.")
                        .requestSchema(Schema("AnalysisCreateRequest"))
                        .responseSchema(Schema("AnalysisReceiptResponse"))
                        .requestHeaders(
                            headerWithName(HttpHeaders.AUTHORIZATION)
                                .description("API key bearer 인증 헤더"),
                            headerWithName("Idempotency-Key")
                                .description("선택 멱등성 키")
                                .optional(),
                        )
                        .requestFields(
                            objectField("input", "analysis 입력"),
                            stringField("input.kind", "입력 종류"),
                            stringField("input.value", "입력 값"),
                        )
                        .responseFields(
                            appSuccessFields() + listOf(
                                objectField("data", "analysis 접수 결과"),
                                stringField("data.analysisId", "analysis ID"),
                                stringField("data.status", "analysis 상태"),
                            ),
                        ),
                ),
            )
    }

    @Test
    fun `analysis 생성 quota 초과 응답을 문서화한다`() {
        every { analysisReceiptService(any()) } throws QuotaExceededException()

        mockMvc.perform(
            postJson(
                path = "/v1/analyses",
                body = analysisCreateRequestPayload(),
            )
                .header(HttpHeaders.AUTHORIZATION, "Bearer ria_test_key")
                .with(apiKeyAuthentication()),
        )
            .andExpect(status().isPaymentRequired)
            .andDo(
                document(
                    "analysis-create-quota-exceeded",
                    ResourceSnippetParameters.builder()
                        .tag("Analysis")
                        .summary("analysis 생성 quota 초과")
                        .description("월간 quota를 초과한 analysis 생성 요청은 실패합니다.")
                        .requestSchema(Schema("AnalysisCreateRequest"))
                        .responseSchema(Schema("AppErrorResponse"))
                        .requestHeaders(
                            headerWithName(HttpHeaders.AUTHORIZATION)
                                .description("API key bearer 인증 헤더"),
                        )
                        .requestFields(
                            objectField("input", "analysis 입력"),
                            stringField("input.kind", "입력 종류"),
                            stringField("input.value", "입력 값"),
                        )
                        .responseFields(appErrorFields(AppErrorType.QUOTA_EXCEEDED)),
                ),
            )
    }

    private fun analysisCreateRequestPayload(): ObjectNode = objectMapper.createObjectNode().apply {
        putObject("input").apply {
            put("kind", "image_url")
            put("value", "https://example.com/image.png")
        }
    }
}
