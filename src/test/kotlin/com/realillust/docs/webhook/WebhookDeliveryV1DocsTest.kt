package com.realillust.docs.webhook

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceDocumentation.parameterWithName
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema
import com.realillust.common.application.pagination.PageResult
import com.realillust.docs.support.AbstractDocsTest
import com.realillust.docs.support.dsl.appSuccessFields
import com.realillust.docs.support.dsl.arrayField
import com.realillust.docs.support.dsl.booleanField
import com.realillust.docs.support.dsl.numberField
import com.realillust.docs.support.dsl.objectField
import com.realillust.docs.support.dsl.stringField
import com.realillust.webhook.application.dto.WebhookAttemptListItemResult
import com.realillust.webhook.application.dto.WebhookDeliveryListItemResult
import com.realillust.webhook.domain.WebhookDeliveryStatus
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.*

class WebhookDeliveryV1DocsTest : AbstractDocsTest() {

    @Test
    fun `웹훅 delivery 목록 조회 응답을 문서화한다`() {
        every {
            getWebhookDeliveriesService(
                any(),
                "org_abc",
                any(),
                null,
                50,
            )
        } returns PageResult(items = listOf(deliveryItem()), hasNext = false, lastCursor = null)

        mockMvc.perform(
            getJson("/v1/organizations/{organizationPublicId}/webhook-deliveries", "org_abc")
                .with(userAuthentication()),
        )
            .andExpect(status().isOk)
            .andDo(
                document(
                    "webhook-delivery-list-success",
                    ResourceSnippetParameters.builder()
                        .tag("Webhook Delivery")
                        .summary("웹훅 delivery 목록 조회")
                        .pathParameters(parameterWithName("organizationPublicId").description("조직 public ID"))
                        .queryParameters(
                            parameterWithName("limit").description("조회 개수").optional(),
                            parameterWithName("cursor").description("다음 페이지 cursor").optional(),
                            parameterWithName("status").description("delivery 상태 필터").optional(),
                            parameterWithName("eventType").description("이벤트 타입 필터").optional(),
                            parameterWithName("endpointId").description("endpoint ID 필터").optional(),
                        )
                        .responseSchema(Schema("WebhookDeliveryPageResponse"))
                        .responseFields(
                            appSuccessFields() + pageFields("data") + listOf(
                                arrayField("data.items", "delivery 목록"),
                                stringField("data.items[].deliveryId", "delivery ID"),
                                numberField("data.items[].endpointId", "endpoint 내부 ID"),
                                numberField("data.items[].analysisId", "analysis 내부 ID"),
                                stringField("data.items[].eventType", "이벤트 타입"),
                                stringField("data.items[].status", "delivery 상태"),
                                numberField("data.items[].attempts", "시도 횟수"),
                                stringField("data.items[].nextAttemptAt", "다음 시도 예정 시각"),
                                numberField("data.items[].lastStatusCode", "마지막 HTTP status code"),
                                stringField("data.items[].lastErrorMessage", "마지막 오류 메시지"),
                                stringField("data.items[].createdAt", "생성 시각"),
                            ),
                        ),
                ),
            )
    }

    @Test
    fun `웹훅 attempt 목록 조회 응답을 문서화한다`() {
        val deliveryId = UUID.fromString("0197be67-89ab-7cde-b012-3456789abcde")
        every {
            getWebhookAttemptsService(
                any(),
                "org_abc",
                deliveryId,
                null,
                50,
            )
        } returns PageResult(items = listOf(attemptItem()), hasNext = false, lastCursor = null)

        mockMvc.perform(
            getJson(
                "/v1/organizations/{organizationPublicId}/webhook-deliveries/{deliveryId}/attempts",
                "org_abc",
                deliveryId,
            ).with(userAuthentication()),
        )
            .andExpect(status().isOk)
            .andDo(
                document(
                    "webhook-attempt-list-success",
                    ResourceSnippetParameters.builder()
                        .tag("Webhook Delivery")
                        .summary("웹훅 delivery attempt 목록 조회")
                        .pathParameters(
                            parameterWithName("organizationPublicId").description("조직 public ID"),
                            parameterWithName("deliveryId").description("delivery ID"),
                        )
                        .queryParameters(
                            parameterWithName("limit").description("조회 개수").optional(),
                            parameterWithName("cursor").description("다음 페이지 cursor").optional(),
                        )
                        .responseSchema(Schema("WebhookAttemptPageResponse"))
                        .responseFields(
                            appSuccessFields() + pageFields("data") + listOf(
                                arrayField("data.items", "attempt 목록"),
                                numberField("data.items[].attemptNumber", "attempt 번호"),
                                numberField("data.items[].responseStatus", "응답 HTTP status"),
                                stringField("data.items[].errorType", "오류 유형"),
                                stringField("data.items[].responseBodyExcerpt", "응답 본문 일부"),
                                numberField("data.items[].latencyMs", "응답 지연 시간(ms)"),
                                stringField("data.items[].createdAt", "생성 시각"),
                            ),
                        ),
                ),
            )
    }

    private fun pageFields(prefix: String) = listOf(
        objectField(prefix, "페이지 응답"),
        booleanField("$prefix.hasNext", "다음 페이지 존재 여부"),
        numberField("$prefix.size", "현재 페이지 item 수"),
        fieldWithPath("$prefix.lastCursor").type(JsonFieldType.NULL).description("다음 페이지 cursor. 다음 페이지가 없으면 null"),
    )

    private fun deliveryItem(): WebhookDeliveryListItemResult = WebhookDeliveryListItemResult(
        cursorId = 10L,
        deliveryId = UUID.fromString("0197be67-89ab-7cde-b012-3456789abcde"),
        endpointId = 1L,
        analysisId = 100L,
        eventType = "analysis.succeeded",
        status = WebhookDeliveryStatus.SUCCEEDED,
        attempts = 1,
        nextAttemptAt = Instant.parse("2026-07-02T00:05:00Z"),
        lastStatusCode = 200,
        lastErrorMessage = "OK",
        createdAt = Instant.parse("2026-07-02T00:00:00Z"),
    )

    private fun attemptItem(): WebhookAttemptListItemResult = WebhookAttemptListItemResult(
        cursorId = 10L,
        attemptNumber = 1,
        responseStatus = 200,
        errorType = "NONE",
        responseBodyExcerpt = "ok",
        latencyMs = 120,
        createdAt = Instant.parse("2026-07-02T00:00:10Z"),
    )
}
