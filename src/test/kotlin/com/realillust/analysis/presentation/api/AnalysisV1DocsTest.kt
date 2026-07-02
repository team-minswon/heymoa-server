package com.realillust.analysis.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceDocumentation.headerWithName
import com.epages.restdocs.apispec.ResourceDocumentation.parameterWithName
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema
import com.fasterxml.jackson.databind.node.ObjectNode
import com.realillust.analysis.application.dto.AnalysisReceiptResult
import com.realillust.analysis.application.dto.AnalysisResult
import com.realillust.analysis.application.exception.QuotaExceededException
import com.realillust.analysis.application.exception.RateLimitExceededException
import com.realillust.common.presentation.api.response.AppErrorType
import com.realillust.idempotency.application.exception.IdempotencyConflictException
import com.realillust.support.AbstractDocsTest
import com.realillust.support.dsl.appErrorFields
import com.realillust.support.dsl.appSuccessFields
import com.realillust.support.dsl.objectField
import com.realillust.support.dsl.stringField
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.*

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
                        .summary("API 분석 요청")
                        .description("이미지 분석을 요청합니다. 멱등성 키를 사용하여 중복 처리를 방지할 수 있습니다.")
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
                        .summary("API 분석 요청")
                        .description("이미지 분석을 요청합니다. 멱등성 키를 사용하여 중복 처리를 방지할 수 있습니다.")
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

    @Test
    fun `analysis 조회 성공 응답을 문서화한다`() {
        val analysisId = UUID.fromString("0197be67-89ab-7cde-b012-3456789abcde")
        every { getAnalysisDetailService(any(), analysisId) } returns AnalysisResult(
            analysisId = analysisId.toString(),
            status = "SUCCEEDED",
        )

        mockMvc.perform(
            getJson("/v1/analyses/{analysisId}", analysisId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer ria_test_key")
                .with(apiKeyAuthentication()),
        )
            .andExpect(status().isOk)
            .andDo(
                document(
                    "analysis-get-success",
                    ResourceSnippetParameters.builder()
                        .tag("Analysis")
                        .summary("분석 결과 조회")
                        .description("분석 ID로 분석의 현재 처리 상태 및 분석 결과 데이터를 조회합니다.")
                        .pathParameters(parameterWithName("analysisId").description("analysis ID"))
                        .requestHeaders(
                            headerWithName(HttpHeaders.AUTHORIZATION)
                                .description("API key bearer 인증 헤더"),
                        )
                        .responseSchema(Schema("AnalysisResponse"))
                        .responseFields(
                            appSuccessFields() + listOf(
                                objectField("data", "analysis"),
                                stringField("data.analysisId", "analysis ID"),
                                stringField("data.status", "analysis 상태"),
                            ),
                        ),
                ),
            )
    }

    @Test
    fun `analysis 생성 rate limit 초과 응답을 문서화한다`() {
        every { analysisReceiptService(any()) } throws RateLimitExceededException()

        mockMvc.perform(
            postJson(path = "/v1/analyses", body = analysisCreateRequestPayload())
                .header(HttpHeaders.AUTHORIZATION, "Bearer ria_test_key")
                .with(apiKeyAuthentication()),
        )
            .andExpect(status().isTooManyRequests)
            .andDo(
                document(
                    "analysis-create-rate-limit-exceeded",
                    ResourceSnippetParameters.builder()
                        .tag("Analysis")
                        .summary("API 분석 요청")
                        .description("이미지 분석을 요청합니다. 멱등성 키를 사용하여 중복 처리를 방지할 수 있습니다.")
                        .requestSchema(Schema("AnalysisCreateRequest"))
                        .responseSchema(Schema("AppErrorResponse"))
                        .requestHeaders(headerWithName(HttpHeaders.AUTHORIZATION).description("API key bearer 인증 헤더"))
                        .requestFields(
                            objectField("input", "analysis 입력"),
                            stringField("input.kind", "입력 종류"),
                            stringField("input.value", "입력 값"),
                        )
                        .responseFields(appErrorFields(AppErrorType.RATE_LIMIT_EXCEEDED)),
                ),
            )
    }

    @Test
    fun `analysis 생성 멱등성 충돌 응답을 문서화한다`() {
        every { analysisReceiptService(any()) } throws IdempotencyConflictException()

        mockMvc.perform(
            postJson(path = "/v1/analyses", body = analysisCreateRequestPayload())
                .header(HttpHeaders.AUTHORIZATION, "Bearer ria_test_key")
                .header("Idempotency-Key", "550e8400-e29b-41d4-a716-446655440000")
                .with(apiKeyAuthentication()),
        )
            .andExpect(status().isConflict)
            .andDo(
                document(
                    "analysis-create-idempotency-conflict",
                    ResourceSnippetParameters.builder()
                        .tag("Analysis")
                        .summary("API 분석 요청")
                        .description("이미지 분석을 요청합니다. 멱등성 키를 사용하여 중복 처리를 방지할 수 있습니다.")
                        .requestSchema(Schema("AnalysisCreateRequest"))
                        .responseSchema(Schema("AppErrorResponse"))
                        .requestHeaders(
                            headerWithName(HttpHeaders.AUTHORIZATION).description("API key bearer 인증 헤더"),
                            headerWithName("Idempotency-Key").description("선택 멱등성 키"),
                        )
                        .requestFields(
                            objectField("input", "analysis 입력"),
                            stringField("input.kind", "입력 종류"),
                            stringField("input.value", "입력 값"),
                        )
                        .responseFields(appErrorFields(AppErrorType.IDEMPOTENCY_CONFLICT)),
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
