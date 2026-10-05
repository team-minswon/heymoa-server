package com.heymoa.integration.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.auth.application.DesktopAuthHandler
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
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.verify
import jakarta.servlet.http.Cookie
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.restdocs.headers.HeaderDocumentation.headerWithName
import org.springframework.restdocs.headers.HeaderDocumentation.requestHeaders
import org.springframework.restdocs.headers.HeaderDocumentation.responseHeaders
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class IntegrationControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var desktopAuthHandler: DesktopAuthHandler

    @Autowired
    private lateinit var startToolConnectionService: StartToolConnectionService

    @Autowired
    private lateinit var completeToolConnectionService: CompleteToolConnectionService

    @Autowired
    private lateinit var disconnectToolService: DisconnectToolService

    @Autowired
    private lateinit var getToolConnectionsService: GetToolConnectionsService

    @Autowired
    private lateinit var integrationProperties: IntegrationProperties

    @Test
    @WithMockMember
    fun `Desktop 연결 ticket을 앱 계정과 workspace에 결합한다`() {
        val state = "s".repeat(43)
        val ticket = "t".repeat(43)
        every {
            desktopAuthHandler.start(
                state,
                null,
                DocsFixtures.MEMBER_ID,
                DocsFixtures.WORKSPACE_ID,
                ToolProvider.LINEAR,
            )
        } returns ticket
        mockMvc.perform(
            post(
                "/v1/workspaces/{workspaceId}/integrations/{provider}/desktop-ticket",
                DocsFixtures.WORKSPACE_ID,
                "LINEAR",
            )
                .contentType(MediaType.APPLICATION_JSON).content("""{"state":"$state"}"""),
        )
            .andExpect(
                status().isOk,
            ).andExpect(
                jsonPath("$.data.authorizeUrl").value("http://localhost:8080/v1/auth/desktop/authorize?ticket=$ticket"),
            )
            .andDo(
                document(
                    "createDesktopIntegrationTicket_Success",
                    resourceDetails().tag(
                        "Integration",
                    ).summary(
                        "데스크톱 도구 연결 ticket",
                    ).description(
                        "앱 ADMIN 계정과 workspace·provider에 결합한 일회용 ticket을 발급한다. 브라우저 Google 계정이 일치해야 연결된다.",
                    ).requestSchema(
                        Schema("DesktopConnectionTicketRequest"),
                    ).responseSchema(Schema("DesktopAuthorizeResponse")),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), providerParameter()),
                        requestFields(
                            fieldWithPath(
                                "state",
                            ).description(
                                "앱이 생성한 callback state",
                            ).docsField(JsonFieldType.STRING, minLength = 32, maxLength = 128),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath(
                                    "data.authorizeUrl",
                                ).description("시스템 브라우저에서 열 URL").docsField(JsonFieldType.STRING),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) {
            desktopAuthHandler.start(
                state,
                null,
                DocsFixtures.MEMBER_ID,
                DocsFixtures.WORKSPACE_ID,
                ToolProvider.LINEAR,
            )
        }
    }

    @Test
    @WithMockMember
    fun `연동을 시작하면 provider authorize로 리다이렉트한다`() {
        every {
            startToolConnectionService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID, ToolProvider.LINEAR)
        } returns ToolConnectionStartResult("https://linear.app/oauth/authorize?client_id=c&state=signed", "nonce-abc")

        mockMvc.perform(
            get(
                "/v1/workspaces/{workspaceId}/integrations/{provider}/authorize",
                DocsFixtures.WORKSPACE_ID,
                "LINEAR",
            ),
        )
            .andExpect(status().isFound)
            .andExpect(header().exists(HttpHeaders.LOCATION))
            .andExpect(header().exists(HttpHeaders.SET_COOKIE))
            .andDo(
                document(
                    identifier = "startWorkspaceIntegration_Success",
                    resourceDetails = integrationResource(
                        "워크스페이스 연동 시작",
                        "도구 연동 OAuth를 시작하고 provider authorize로 리다이렉트한다. ADMIN만 가능.",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), providerParameter()),
                        responseHeaders(
                            headerWithName(HttpHeaders.LOCATION).description("provider의 OAuth authorize URL"),
                            headerWithName(HttpHeaders.SET_COOKIE).description("CSRF 방지용 nonce 쿠키(HttpOnly)"),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            startToolConnectionService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID, ToolProvider.LINEAR)
        }
    }

    @Test
    @WithMockMember
    fun `ADMIN이 아니면 연동 시작이 거부된다`() {
        every { startToolConnectionService(any(), any(), any()) } throws WorkspaceAccessDeniedException()

        mockMvc.perform(
            get(
                "/v1/workspaces/{workspaceId}/integrations/{provider}/authorize",
                DocsFixtures.WORKSPACE_ID,
                "LINEAR",
            ),
        )
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(
                document(
                    identifier = "startWorkspaceIntegration_WorkspaceAccessDeniedException",
                    resourceDetails = integrationResource(
                        "워크스페이스 연동 시작",
                        "도구 연동 OAuth를 시작하고 provider authorize로 리다이렉트한다. ADMIN만 가능.",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), providerParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `워크스페이스 멤버가 아니면 연동 시작이 404를 응답한다`() {
        every { startToolConnectionService(any(), any(), any()) } throws WorkspaceNotFoundException()

        mockMvc.perform(
            get(
                "/v1/workspaces/{workspaceId}/integrations/{provider}/authorize",
                DocsFixtures.WORKSPACE_ID,
                "LINEAR",
            ),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "startWorkspaceIntegration_WorkspaceNotFoundException",
                    resourceDetails = integrationResource(
                        "워크스페이스 연동 시작",
                        "도구 연동 OAuth를 시작하고 provider authorize로 리다이렉트한다. ADMIN만 가능.",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), providerParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `지원하지 않는 provider로 연동을 시작하면 400을 응답한다`() {
        mockMvc.perform(
            get(
                "/v1/workspaces/{workspaceId}/integrations/{provider}/authorize",
                DocsFixtures.WORKSPACE_ID,
                "INVALID",
            ),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "startWorkspaceIntegration_BadRequest",
                    resourceDetails = integrationResource(
                        "워크스페이스 연동 시작",
                        "도구 연동 OAuth를 시작하고 provider authorize로 리다이렉트한다. ADMIN만 가능.",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), providerParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { startToolConnectionService(any(), any(), any()) }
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
                    identifier = "completeWorkspaceIntegration_Success",
                    resourceDetails = integrationResource(
                        "워크스페이스 연동 콜백",
                        "provider OAuth 콜백을 처리하고 웹으로 리다이렉트한다. (permitAll) " +
                            "redirect URI는 provider에 사전 등록된 고정 경로여야 하므로 워크스페이스 경로를 쓰지 않는다 — " +
                            "workspaceId는 서명된 state에서 복원한다.",
                    ),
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
    fun `provider가 오류를 반환한 콜백은 nonce 쿠키를 지우지 않는다`() {
        // 콜백은 permitAll이라 누구나 ?error= 로 부를 수 있다. 여기서 nonce 쿠키를 만료시키면
        // 같은 브라우저에서 진행 중이던 정상 연동이 state/nonce 검증에 실패한다.
        every { integrationProperties.webRedirectUri } returns "https://web.test/settings/integrations"

        mockMvc.perform(
            get("/v1/integrations/{provider}/callback", "LINEAR")
                .param("error", "access_denied")
                .cookie(Cookie("integration_oauth_nonce_LINEAR", "nonce-abc"))
                .header(HttpHeaders.COOKIE, "integration_oauth_nonce_LINEAR=nonce-abc"),
        )
            .andExpect(status().isFound)
            .andExpect(header().string(HttpHeaders.LOCATION, containsString("status=error")))
            .andExpect(header().string(HttpHeaders.LOCATION, containsString("provider=LINEAR")))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
            .andDo(
                document(
                    identifier = "completeWorkspaceIntegration_BadRequest",
                    resourceDetails = integrationResource(
                        "워크스페이스 연동 콜백",
                        "provider OAuth 콜백을 처리하고 웹으로 리다이렉트한다. (permitAll) " +
                            "redirect URI는 provider에 사전 등록된 고정 경로여야 하므로 워크스페이스 경로를 쓰지 않는다 — " +
                            "workspaceId는 서명된 state에서 복원한다.",
                    ),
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

        verify(exactly = 0) { completeToolConnectionService(any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `연동을 해제한다`() {
        every {
            disconnectToolService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID, ToolProvider.GITHUB)
        } just Runs

        mockMvc.perform(
            delete("/v1/workspaces/{workspaceId}/integrations/{provider}", DocsFixtures.WORKSPACE_ID, "GITHUB"),
        )
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "disconnectWorkspaceIntegration_Success",
                    resourceDetails = integrationResource("워크스페이스 연동 해제", "도구 연동을 해제한다. ADMIN만 가능."),
                    snippets = arrayOf(pathParameters(workspaceIdParameter(), providerParameter())),
                ),
            )

        verify(exactly = 1) {
            disconnectToolService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID, ToolProvider.GITHUB)
        }
    }

    @Test
    @WithMockMember
    fun `ADMIN이 아니면 연동 해제가 거부된다`() {
        every { disconnectToolService(any(), any(), any()) } throws WorkspaceAccessDeniedException()

        mockMvc.perform(
            delete("/v1/workspaces/{workspaceId}/integrations/{provider}", DocsFixtures.WORKSPACE_ID, "GITHUB"),
        )
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(
                document(
                    identifier = "disconnectWorkspaceIntegration_WorkspaceAccessDeniedException",
                    resourceDetails = integrationResource(
                        "워크스페이스 연동 해제",
                        "도구 연동을 해제한다. ADMIN만 가능.",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), providerParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `없는 연동을 해제하면 404를 응답한다`() {
        every { disconnectToolService(any(), any(), any()) } throws IntegrationNotFoundException()

        mockMvc.perform(
            delete("/v1/workspaces/{workspaceId}/integrations/{provider}", DocsFixtures.WORKSPACE_ID, "GITHUB"),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("INTEGRATION_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "disconnectWorkspaceIntegration_IntegrationNotFoundException",
                    resourceDetails = integrationResource(
                        "워크스페이스 연동 해제",
                        "도구 연동을 해제한다. ADMIN만 가능.",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), providerParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `지원하지 않는 provider로 연동을 해제하면 400을 응답한다`() {
        mockMvc.perform(
            delete("/v1/workspaces/{workspaceId}/integrations/{provider}", DocsFixtures.WORKSPACE_ID, "INVALID"),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "disconnectWorkspaceIntegration_BadRequest",
                    resourceDetails = integrationResource(
                        "워크스페이스 연동 해제",
                        "도구 연동을 해제한다. ADMIN만 가능.",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), providerParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { disconnectToolService(any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `연동 상태 목록을 조회한다`() {
        every { getToolConnectionsService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) } returns listOf(
            ToolConnectionStatusResult(ToolProvider.LINEAR, true, "김민수", Instant.parse("2026-07-22T00:00:00Z")),
            ToolConnectionStatusResult(ToolProvider.GITHUB, false, null, null),
        )

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/integrations", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.integrations[0].provider").value("LINEAR"))
            .andExpect(jsonPath("$.data.integrations[0].connected").value(true))
            .andExpect(jsonPath("$.data.integrations[0].connectedBy").value("김민수"))
            .andDo(
                document(
                    identifier = "getWorkspaceIntegrations_Success",
                    resourceDetails = integrationResource(
                        "워크스페이스 연동 상태 조회",
                        "워크스페이스에 연결된 도구 연동 상태를 provider별로 조회한다. MEMBER 이상 열람 가능.",
                        responseSchema = "ToolConnectionsResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.integrations[].provider").description("연동 provider")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "LINEAR",
                                        enumValues = ToolProvider.entries.map { it.name },
                                    ),
                                fieldWithPath("data.integrations[].connected").description("연동 여부")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                                fieldWithPath("data.integrations[].connectedBy").optional()
                                    .description("연동한 ADMIN 표시 이름 (미연동 시 null)")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        contractRequired = true,
                                        example = "김민수",
                                    ),
                                fieldWithPath("data.integrations[].connectedAt").optional()
                                    .description("연동 시각 (미연동 시 null)")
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
    fun `워크스페이스 멤버가 아니면 연동 상태 조회가 404를 응답한다`() {
        every { getToolConnectionsService(any(), any()) } throws WorkspaceNotFoundException()

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/integrations", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getWorkspaceIntegrations_WorkspaceNotFoundException",
                    resourceDetails = integrationResource(
                        "워크스페이스 연동 상태 조회",
                        "워크스페이스에 연결된 도구 연동 상태를 provider별로 조회한다. MEMBER 이상 열람 가능.",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun integrationResource(
        summary: String,
        description: String,
        requestSchema: String? = null,
        responseSchema: String? = null,
    ) = resourceDetails()
        .tag("WorkspaceIntegration")
        .summary(summary)
        .description(description)
        .apply {
            requestSchema?.let { requestSchema(Schema(it)) }
            responseSchema?.let { responseSchema(Schema(it)) }
        }

    private fun workspaceIdParameter(): ParameterDescriptor =
        tsidParameter("workspaceId", "워크스페이스 식별자", DocsFixtures.WORKSPACE_ID)

    private fun providerParameter(): ParameterDescriptor = parameterWithName("provider")
        .description("연동 provider (LINEAR, GITHUB)")
        .docsParameter(example = "LINEAR", enumValues = ToolProvider.entries.map { it.name })

    private fun optionalQueryParameter(name: String, description: String, example: String): ParameterDescriptor =
        parameterWithName(name).description(description).docsParameter(optional = true, example = example)
}
