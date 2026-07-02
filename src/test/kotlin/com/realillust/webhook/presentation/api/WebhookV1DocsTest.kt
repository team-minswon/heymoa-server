package com.realillust.webhook.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceDocumentation.parameterWithName
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema
import com.realillust.support.AbstractDocsTest
import com.realillust.support.dsl.appSuccessFields
import com.realillust.support.dsl.arrayField
import com.realillust.support.dsl.booleanField
import com.realillust.support.dsl.objectField
import com.realillust.support.dsl.stringField
import com.realillust.webhook.application.dto.WebhookEndpointResult
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.*

class WebhookV1DocsTest : AbstractDocsTest() {

    @Test
    fun `웹훅 endpoint 생성 응답을 문서화한다`() {
        every { createWebhookEndpointService(any()) } returns webhookEndpoint()

        mockMvc.perform(
            post("/v1/organizations/{organizationId}/webhooks", "org_abc")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(webhookRequest()))
                .with(userAuthentication()),
        )
            .andExpect(status().isCreated)
            .andDo(
                document(
                    "webhook-endpoint-create-success",
                    ResourceSnippetParameters.builder()
                        .tag("Webhook")
                        .summary("웹훅 endpoint 생성")
                        .description("조직의 수신 웹훅 엔드포인트를 등록합니다.")
                        .pathParameters(parameterWithName("organizationId").description("조직 public ID"))
                        .requestSchema(Schema("WebhookEndpointRequest"))
                        .responseSchema(Schema("WebhookEndpointResponse"))
                        .requestFields(webhookRequestFields())
                        .responseFields(webhookEndpointResponseFields()),
                ),
            )
    }

    @Test
    fun `웹훅 endpoint 목록 조회 응답을 문서화한다`() {
        every { getWebhookEndpointsService(any(), "org_abc", null) } returns
            listOf(webhookEndpoint())

        mockMvc.perform(getJson("/v1/organizations/{organizationId}/webhooks", "org_abc").with(userAuthentication()))
            .andExpect(status().isOk)
            .andDo(
                document(
                    "webhook-endpoint-list-success",
                    ResourceSnippetParameters.builder()
                        .tag("Webhook")
                        .summary("웹훅 endpoint 목록 조회")
                        .description("조직에 등록된 웹훅 엔드포인트들의 목록을 조회합니다.")
                        .pathParameters(parameterWithName("organizationId").description("조직 public ID"))
                        .queryParameters(parameterWithName("enabled").description("활성화 여부 필터").optional())
                        .responseSchema(Schema("WebhookEndpointListResponse"))
                        .responseFields(
                            appSuccessFields() + listOf(
                                arrayField("data", "웹훅 endpoint 목록"),
                            ) + webhookEndpointFields("data[]"),
                        ),
                ),
            )
    }

    @Test
    fun `웹훅 endpoint 수정 응답을 문서화한다`() {
        every { updateWebhookEndpointService(any()) } returns webhookEndpoint(enabled = false)

        mockMvc.perform(
            patch("/v1/organizations/{organizationId}/webhooks/{webhookId}", "org_abc", WEBHOOK_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(webhookRequest(enabled = false)))
                .with(userAuthentication()),
        )
            .andExpect(status().isOk)
            .andDo(
                document(
                    "webhook-endpoint-update-success",
                    ResourceSnippetParameters.builder()
                        .tag("Webhook")
                        .summary("웹훅 endpoint 수정")
                        .description("웹훅 엔드포인트의 활성화 상태나 URL 등을 수정합니다.")
                        .pathParameters(
                            parameterWithName("organizationId").description("조직 public ID"),
                            parameterWithName("webhookId").description("웹훅 endpoint ID"),
                        )
                        .requestSchema(Schema("WebhookEndpointRequest"))
                        .responseSchema(Schema("WebhookEndpointResponse"))
                        .requestFields(webhookRequestFields())
                        .responseFields(webhookEndpointResponseFields()),
                ),
            )
    }

    @Test
    fun `웹훅 endpoint 삭제 응답을 문서화한다`() {
        every { deleteWebhookEndpointService(any(), "org_abc", WEBHOOK_ID) } just Runs

        mockMvc.perform(
            delete("/v1/organizations/{organizationId}/webhooks/{webhookId}", "org_abc", WEBHOOK_ID)
                .accept(MediaType.APPLICATION_JSON)
                .with(userAuthentication()),
        )
            .andExpect(status().isOk)
            .andDo(
                document(
                    "webhook-endpoint-delete-success",
                    ResourceSnippetParameters.builder()
                        .tag("Webhook")
                        .summary("웹훅 endpoint 삭제")
                        .description("등록된 웹훅 엔드포인트를 제거합니다.")
                        .pathParameters(
                            parameterWithName("organizationId").description("조직 public ID"),
                            parameterWithName("webhookId").description("웹훅 endpoint ID"),
                        )
                        .responseSchema(Schema("AppUnitResponse"))
                        .responseFields(
                            appSuccessFields() + listOf(
                                fieldWithPath("data").type(JsonFieldType.NULL).description("반환 데이터 없음"),
                            ),
                        ),
                ),
            )
    }

    private fun webhookRequest(enabled: Boolean = true) = objectMapper.createObjectNode()
        .put("url", "https://customer.example.com/webhooks/realillust")
        .put("enabled", enabled)
        .put("secret", "whsec_test")

    private fun webhookRequestFields() = listOf(
        stringField("url", "웹훅 endpoint URL", maxLength = 2048, required = true),
        booleanField("enabled", "활성화 여부"),
        stringField("secret", "웹훅 서명 secret", maxLength = 255, required = false),
    )

    private fun webhookEndpointResponseFields() = appSuccessFields() + listOf(
        objectField("data", "웹훅 endpoint"),
    ) + webhookEndpointFields("data")

    private fun webhookEndpointFields(prefix: String) = listOf(
        stringField("$prefix.id", "웹훅 endpoint ID"),
        stringField("$prefix.url", "웹훅 endpoint URL"),
        booleanField("$prefix.enabled", "활성화 여부"),
        booleanField("$prefix.hasSecret", "secret 설정 여부"),
    )

    private fun webhookEndpoint(enabled: Boolean = true): WebhookEndpointResult = WebhookEndpointResult(
        id = WEBHOOK_ID.toString(),
        url = "https://customer.example.com/webhooks/realillust",
        enabled = enabled,
        hasSecret = true,
    )

    companion object {
        private val WEBHOOK_ID: UUID = UUID.fromString("0197be67-89ab-7cde-b012-3456789abcde")
    }
}
