package com.heymoa.integration.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.integration.application.CompleteToolConnectionService
import com.heymoa.integration.application.DisconnectToolService
import com.heymoa.integration.application.GetToolConnectionsService
import com.heymoa.integration.application.StartToolConnectionService
import com.heymoa.integration.application.dto.ToolConnectionStartResult
import com.heymoa.integration.application.dto.ToolConnectionStatusResult
import com.heymoa.integration.application.exception.IntegrationNotFoundException
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.IntegrationProperties
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.ninjasquad.springmockk.MockkBean
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.verify
import jakarta.servlet.http.Cookie
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.restdocs.headers.HeaderDocumentation.headerWithName
import org.springframework.restdocs.headers.HeaderDocumentation.requestHeaders
import org.springframework.restdocs.headers.HeaderDocumentation.responseHeaders
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

@WebMvcTest(IntegrationController::class)
class IntegrationControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var startToolConnectionService: StartToolConnectionService

    @MockkBean
    private lateinit var completeToolConnectionService: CompleteToolConnectionService

    @MockkBean
    private lateinit var disconnectToolService: DisconnectToolService

    @MockkBean
    private lateinit var getToolConnectionsService: GetToolConnectionsService

    @MockkBean
    private lateinit var integrationProperties: IntegrationProperties

    @Test
    @WithMockMember
    fun `연동을 시작하면 provider authorize로 리다이렉트한다`() {
        every { startToolConnectionService(DocsFixtures.MEMBER_ID, ToolProvider.LINEAR) } returns
            ToolConnectionStartResult("https://linear.app/oauth/authorize?client_id=c&state=signed", "nonce-abc")

        mockMvc.perform(get("/v1/integrations/{provider}/authorize", "LINEAR"))
            .andExpect(status().isFound)
            .andExpect(header().exists(HttpHeaders.LOCATION))
            .andExpect(header().exists(HttpHeaders.SET_COOKIE))
            .andDo(
                document(
                    identifier = "startToolConnection_Success",
                    resourceDetails = integrationResource("연동 시작", "도구 연동 OAuth를 시작하고 provider authorize로 리다이렉트한다."),
                    snippets = arrayOf(
                        pathParameters(providerParameter()),
                        responseHeaders(
                            headerWithName(HttpHeaders.LOCATION).description("provider의 OAuth authorize URL"),
                            headerWithName(HttpHeaders.SET_COOKIE).description("CSRF 방지용 nonce 쿠키(HttpOnly)"),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { startToolConnectionService(DocsFixtures.MEMBER_ID, ToolProvider.LINEAR) }
    }

    @Test
    fun `콜백을 받으면 웹으로 리다이렉트한다`() {
        every { integrationProperties.webRedirectUri } returns "https://web.test/settings/integrations"
        every { completeToolConnectionService("signed-state", "nonce-abc", "auth-code") } returns ToolProvider.LINEAR

        mockMvc.perform(
            get("/v1/integrations/{provider}/callback", "LINEAR")
                .param("code", "auth-code")
                .param("state", "signed-state")
                .cookie(Cookie("integration_oauth_nonce_LINEAR", "nonce-abc"))
                .header(HttpHeaders.COOKIE, "integration_oauth_nonce_LINEAR=nonce-abc"),
        )
            .andExpect(status().isFound)
            .andExpect(header().string(HttpHeaders.LOCATION, containsString("status=connected")))
            .andDo(
                document(
                    identifier = "completeToolConnection_Success",
                    resourceDetails = integrationResource("연동 콜백", "provider OAuth 콜백을 처리하고 웹으로 리다이렉트한다. (permitAll)"),
                    snippets = arrayOf(
                        pathParameters(providerParameter()),
                        requestHeaders(
                            headerWithName(HttpHeaders.COOKIE).optional()
                                .description("integration_oauth_nonce_{provider} — 성공 콜백에 필요한 nonce 쿠키"),
                        ),
                        queryParameters(
                            optionalQueryParameter("code", "provider가 발급한 authorization code (성공 콜백)", "auth-code"),
                            optionalQueryParameter("state", "서명된 OAuth state (성공 콜백)", "signed-state"),
                            optionalQueryParameter("error", "provider가 거부·오류 시 전달하는 코드 (실패 콜백)", "access_denied"),
                        ),
                        responseHeaders(headerWithName(HttpHeaders.LOCATION).description("연동 결과를 담은 웹 리다이렉트 URL")),
                    ),
                ),
            )

        verify(exactly = 1) { completeToolConnectionService("signed-state", "nonce-abc", "auth-code") }
    }

    @Test
    @WithMockMember
    fun `연동을 해제한다`() {
        every { disconnectToolService(DocsFixtures.MEMBER_ID, ToolProvider.GITHUB) } just Runs

        mockMvc.perform(delete("/v1/integrations/{provider}", "GITHUB"))
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "disconnectTool_Success",
                    resourceDetails = integrationResource("연동 해제", "도구 연동을 해제한다."),
                    snippets = arrayOf(pathParameters(providerParameter())),
                ),
            )

        verify(exactly = 1) { disconnectToolService(DocsFixtures.MEMBER_ID, ToolProvider.GITHUB) }
    }

    @Test
    @WithMockMember
    fun `없는 연동을 해제하면 404를 응답한다`() {
        every { disconnectToolService(any(), any()) } throws IntegrationNotFoundException()

        mockMvc.perform(delete("/v1/integrations/{provider}", "GITHUB"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("INTEGRATION_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "disconnectTool_IntegrationNotFoundException",
                    resourceDetails = integrationResource("연동 해제", "도구 연동을 해제한다.", responseSchema = "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(providerParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `연동 상태 목록을 조회한다`() {
        every { getToolConnectionsService(DocsFixtures.MEMBER_ID) } returns listOf(
            ToolConnectionStatusResult(ToolProvider.LINEAR, true, "read", Instant.parse("2026-07-22T00:00:00Z")),
            ToolConnectionStatusResult(ToolProvider.GITHUB, false, null, null),
        )

        mockMvc.perform(get("/v1/integrations").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.connections[0].provider").value("LINEAR"))
            .andExpect(jsonPath("$.data.connections[0].connected").value(true))
            .andDo(
                document(
                    identifier = "getToolConnections_Success",
                    resourceDetails = integrationResource(
                        "연동 상태 조회",
                        "유저의 도구 연동 상태를 provider별로 조회한다.",
                        responseSchema = "ToolConnectionsResponse",
                    ),
                    snippets = arrayOf(
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.connections[].provider").description("연동 provider")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "LINEAR",
                                        enumValues = ToolProvider.entries.map {
                                            it.name
                                        },
                                    ),
                                fieldWithPath("data.connections[].connected").description("연동 여부")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                                fieldWithPath("data.connections[].scope").optional().description("연동 스코프 (미연동 시 null)")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        contractRequired = true,
                                        example = "read",
                                    ),
                                fieldWithPath(
                                    "data.connections[].connectedAt",
                                ).optional().description("연동 시각 (미연동 시 null)")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        contractRequired = true,
                                        format = "date-time",
                                        example = "2026-07-22T00:00:00Z",
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `지원하지 않는 provider로 연동을 시작하면 400을 응답한다`() {
        mockMvc.perform(get("/v1/integrations/{provider}/authorize", "INVALID"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "startToolConnection_BadRequest",
                    resourceDetails = integrationResource(
                        "연동 시작",
                        "도구 연동 OAuth를 시작한다.",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(providerParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { startToolConnectionService(any(), any()) }
    }

    @Test
    @WithMockMember
    fun `지원하지 않는 provider로 연동을 해제하면 400을 응답한다`() {
        mockMvc.perform(delete("/v1/integrations/{provider}", "INVALID"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "disconnectTool_BadRequest",
                    resourceDetails = integrationResource("연동 해제", "도구 연동을 해제한다.", responseSchema = "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(providerParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { disconnectToolService(any(), any()) }
    }

    private fun integrationResource(
        summary: String,
        description: String,
        requestSchema: String? = null,
        responseSchema: String? = null,
    ) = resourceDetails()
        .tag("Integration")
        .summary(summary)
        .description(description)
        .apply {
            requestSchema?.let { requestSchema(Schema(it)) }
            responseSchema?.let { responseSchema(Schema(it)) }
        }

    private fun providerParameter(): ParameterDescriptor = parameterWithName("provider")
        .description("연동 provider (LINEAR, GITHUB)")
        .docsParameter(example = "LINEAR", enumValues = ToolProvider.entries.map { it.name })

    private fun optionalQueryParameter(name: String, description: String, example: String): ParameterDescriptor =
        parameterWithName(name).description(description).docsParameter(optional = true, example = example)
}
