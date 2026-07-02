package com.realillust.apikey.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceDocumentation.parameterWithName
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema
import com.realillust.apikey.application.dto.ApiKeyCreateResult
import com.realillust.apikey.application.dto.ApiKeyCreatedByResult
import com.realillust.apikey.application.dto.ApiKeyListItem
import com.realillust.common.presentation.api.response.AppErrorType
import com.realillust.support.AbstractDocsTest
import com.realillust.support.dsl.appErrorFields
import com.realillust.support.dsl.appSuccessFields
import com.realillust.support.dsl.arrayField
import com.realillust.support.dsl.documentResource
import com.realillust.support.dsl.numberField
import com.realillust.support.dsl.objectField
import com.realillust.support.dsl.stringField
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class ApiKeyV1DocsTest : AbstractDocsTest() {

    @Test
    fun `API key 목록 조회 응답을 문서화한다`() {
        every {
            getApiKeysService(any(), "org_abc", any(), 50)
        } returns listOf(apiKeyItem())

        mockMvc.perform(
            getJson("/v1/organizations/{organizationPublicId}/api-keys", "org_abc").with(userAuthentication()),
        )
            .andExpect(status().isOk)
            .andDo(
                documentResource(
                    "api-key-list-success",
                    ResourceSnippetParameters.builder()
                        .tag("API Key")
                        .summary("API key 목록 조회")
                        .description("조직에 발급된 API key들의 목록을 조회합니다.")
                        .pathParameters(parameterWithName("organizationPublicId").description("조직 public ID"))
                        .queryParameters(
                            parameterWithName("status").description("조회 상태: active, revoked, all").optional(),
                            parameterWithName("limit").description("조회 개수").optional(),
                        )
                        .responseSchema(Schema("ApiKeyListResponse"))
                        .responseFields(
                            appSuccessFields() + listOf(
                                objectField("data", "API key 목록 응답"),
                                arrayField("data.items", "API key 목록"),
                            ) + apiKeyItemFields("data.items[]"),
                        ),
                ),
            )
    }

    @Test
    fun `API key 생성 응답을 문서화한다`() {
        every { createApiKeyService(any(), "org_abc", "Production") } returns
            ApiKeyCreateResult(
                id = "ak_123",
                name = "Production",
                secretKey = "ria_live_secret",
                maskedKey = "ria_live_****1234",
                status = "ACTIVE",
                createdAt = Instant.parse("2026-07-02T00:00:00Z"),
            )

        val body = objectMapper.createObjectNode().put("name", "Production")

        mockMvc.perform(
            post("/v1/organizations/{organizationPublicId}/api-keys", "org_abc")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body))
                .with(userAuthentication()),
        )
            .andExpect(status().isCreated)
            .andDo(
                document(
                    "api-key-create-success",
                    ResourceSnippetParameters.builder()
                        .tag("API Key")
                        .summary("API key 생성")
                        .description("조직의 새로운 API key를 발급합니다. 보안 키는 생성 직후 1회만 제공됩니다.")
                        .pathParameters(parameterWithName("organizationPublicId").description("조직 public ID"))
                        .requestSchema(Schema("CreateApiKeyRequest"))
                        .responseSchema(Schema("ApiKeyCreateResponse"))
                        .requestFields(stringField("name", "API key 이름", maxLength = 255, required = false))
                        .responseFields(
                            appSuccessFields() + listOf(
                                objectField("data", "생성된 API key"),
                                stringField("data.id", "API key ID"),
                                stringField("data.name", "API key 이름"),
                                stringField("data.secretKey", "원본 secret key"),
                                stringField("data.maskedKey", "마스킹된 key"),
                                stringField("data.status", "API key 상태"),
                                stringField("data.createdAt", "생성 시각"),
                            ),
                        ),
                ),
            )
    }

    @Test
    fun `API key 이름 수정 응답을 문서화한다`() {
        every {
            updateApiKeyNameService(any(), "org_abc", "ak_123", "Renamed")
        } returns apiKeyItem(name = "Renamed")

        val body = objectMapper.createObjectNode().put("name", "Renamed")

        mockMvc.perform(
            patch("/v1/organizations/{organizationPublicId}/api-keys/{keyId}", "org_abc", "ak_123")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body))
                .with(userAuthentication()),
        )
            .andExpect(status().isOk)
            .andDo(
                document(
                    "api-key-update-success",
                    ResourceSnippetParameters.builder()
                        .tag("API Key")
                        .summary("API key 이름 수정")
                        .description("발급된 API key의 표시 이름을 수정합니다.")
                        .pathParameters(
                            parameterWithName("organizationPublicId").description("조직 public ID"),
                            parameterWithName("keyId").description("API key ID"),
                        )
                        .requestSchema(Schema("UpdateApiKeyRequest"))
                        .responseSchema(Schema("ApiKeyResponse"))
                        .requestFields(stringField("name", "변경할 API key 이름", maxLength = 255, required = false))
                        .responseFields(
                            appSuccessFields() + listOf(objectField("data", "API key")) + apiKeyItemFields("data"),
                        ),
                ),
            )
    }

    @Test
    fun `API key 폐기 응답을 문서화한다`() {
        every {
            revokeApiKeyService(any(), "org_abc", "ak_123")
        } returns apiKeyItem(status = "REVOKED")

        mockMvc.perform(
            post("/v1/organizations/{organizationPublicId}/api-keys/{keyId}/revoke", "org_abc", "ak_123")
                .accept(MediaType.APPLICATION_JSON)
                .with(userAuthentication()),
        )
            .andExpect(status().isOk)
            .andDo(
                document(
                    "api-key-revoke-success",
                    ResourceSnippetParameters.builder()
                        .tag("API Key")
                        .summary("API key 만료")
                        .description("발급된 API key를 만료 처리하여 즉시 비활성화합니다.")
                        .pathParameters(
                            parameterWithName("organizationPublicId").description("조직 public ID"),
                            parameterWithName("keyId").description("API key ID"),
                        )
                        .responseSchema(Schema("ApiKeyResponse"))
                        .responseFields(
                            appSuccessFields() + listOf(objectField("data", "API key")) + apiKeyItemFields("data"),
                        ),
                ),
            )
    }

    @Test
    fun `API key 생성 validation 실패 응답을 문서화한다`() {
        val body = objectMapper.createObjectNode().put("name", "a".repeat(256))

        mockMvc.perform(
            post("/v1/organizations/{organizationPublicId}/api-keys", "org_abc")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body))
                .with(userAuthentication()),
        )
            .andExpect(status().isBadRequest)
            .andDo(
                document(
                    "api-key-create-validation-failed",
                    ResourceSnippetParameters.builder()
                        .tag("API Key")
                        .summary("API key 생성")
                        .description("조직의 새로운 API key를 발급합니다. 보안 키는 생성 직후 1회만 제공됩니다.")
                        .pathParameters(parameterWithName("organizationPublicId").description("조직 public ID"))
                        .requestSchema(Schema("CreateApiKeyRequest"))
                        .responseSchema(Schema("AppErrorResponse"))
                        .requestFields(stringField("name", "API key 이름", maxLength = 255, required = false))
                        .responseFields(appErrorFields(AppErrorType.BAD_REQUEST)),
                ),
            )
    }

    private fun apiKeyItem(name: String = "Production", status: String = "ACTIVE"): ApiKeyListItem = ApiKeyListItem(
        id = "ak_123",
        name = name,
        maskedKey = "ria_live_****1234",
        status = status,
        createdAt = Instant.parse("2026-07-02T00:00:00Z"),
        lastUsedAt = null,
        createdBy = ApiKeyCreatedByResult(id = 1L, name = "Kim"),
    )

    private fun apiKeyItemFields(prefix: String) = listOf(
        stringField("$prefix.id", "API key ID"),
        stringField("$prefix.name", "API key 이름"),
        stringField("$prefix.maskedKey", "마스킹된 key"),
        stringField("$prefix.status", "API key 상태"),
        stringField("$prefix.createdAt", "생성 시각"),
        fieldWithPath("$prefix.lastUsedAt").type(JsonFieldType.NULL).description("마지막 사용 시각"),
        objectField("$prefix.createdBy", "생성자"),
        numberField("$prefix.createdBy.id", "생성자 ID"),
        stringField("$prefix.createdBy.name", "생성자 이름"),
    )
}
