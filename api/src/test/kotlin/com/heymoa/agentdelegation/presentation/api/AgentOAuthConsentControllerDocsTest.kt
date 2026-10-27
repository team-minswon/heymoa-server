package com.heymoa.agentdelegation.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.agentdelegation.application.ApproveAgentOAuthConsentService
import com.heymoa.agentdelegation.application.DenyAgentOAuthConsentService
import com.heymoa.agentdelegation.application.GetAgentOAuthConsentService
import com.heymoa.agentdelegation.application.PendingAgentOAuthConsent
import com.heymoa.agentdelegation.application.exception.AgentAccessDisabledException
import com.heymoa.agentdelegation.application.exception.AgentOAuthRequestNotFoundException
import com.heymoa.agentdelegation.application.exception.AgentOAuthWriteScopeNotRequestedException
import com.heymoa.agentdelegation.domain.AgentOAuthScopes
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.tsidField
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class AgentOAuthConsentControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var getAgentOAuthConsentService: GetAgentOAuthConsentService

    @Autowired
    private lateinit var approveAgentOAuthConsentService: ApproveAgentOAuthConsentService

    @Autowired
    private lateinit var denyAgentOAuthConsentService: DenyAgentOAuthConsentService

    @Test
    @WithMockMember
    fun `동의를 기다리는 인가 요청의 에이전트와 돌아갈 곳과 요청 범위를 조회한다`() {
        every { getAgentOAuthConsentService(DocsFixtures.MEMBER_ID, STATE) } returns pending()

        performGet()
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.clientName").value(CLIENT_NAME))
            .andDo(
                document(
                    identifier = "getAgentOAuthConsent_Success",
                    resourceDetails = getResource(Schema("AgentOAuthConsentResponse")),
                    snippets = arrayOf(
                        queryParameters(stateParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.clientName")
                                    .description(
                                        "에이전트가 스스로 등록한 이름. HeyMoa 가 확인한 값이 아니라 사칭될 수 있어 " +
                                            "돌아갈 호스트와 함께 보인다",
                                    )
                                    .docsField(JsonFieldType.STRING, example = CLIENT_NAME),
                                fieldWithPath("data.redirectHost")
                                    .description("허락하면 브라우저가 돌아갈 곳의 호스트(에이전트의 콜백)")
                                    .docsField(JsonFieldType.STRING, example = REDIRECT_HOST),
                                fieldWithPath("data.scopes")
                                    .description(
                                        "요청한 범위. mcp:read 는 읽기이고 늘 있다(없이 요청해도 서버가 더한다). mcp:write 는 " +
                                            "할 일 만들기·고치기이고, 있을 때만 허락하며 할 일 변경 허용(allowTaskChanges)을 고르게 한다",
                                    )
                                    .docsField(JsonFieldType.ARRAY, example = AgentOAuthScopes.ALL.toList()),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getAgentOAuthConsentService(DocsFixtures.MEMBER_ID, STATE) }
    }

    @Test
    @WithMockMember
    fun `없거나 끝났거나 남의 인가 요청은 찾을 수 없다고 응답한다`() {
        every { getAgentOAuthConsentService(any(), any()) } throws AgentOAuthRequestNotFoundException()

        performGet()
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_OAUTH_REQUEST_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getAgentOAuthConsent_AgentOAuthRequestNotFoundException",
                    resourceDetails = getResource(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        queryParameters(stateParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `허락하면 위임을 만들고 인가 코드를 실은 돌아갈 주소를 돌려준다`() {
        every {
            approveAgentOAuthConsentService(DocsFixtures.MEMBER_ID, STATE, DocsFixtures.WORKSPACE_ID, true)
        } returns APPROVED_REDIRECT

        performApprove(DocsFixtures.WORKSPACE_ID, allowTaskChanges = true)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.redirectUri").value(APPROVED_REDIRECT))
            .andDo(
                document(
                    identifier = "approveAgentOAuthConsent_Success",
                    resourceDetails = approveResource(Schema("AgentOAuthConsentRedirectResponse")),
                    snippets = arrayOf(
                        requestFields(approveRequestFields()),
                        responseFields(redirectFields("인가 코드와 에이전트의 state 를 실은", APPROVED_REDIRECT)),
                    ),
                ),
            )

        verify(exactly = 1) {
            approveAgentOAuthConsentService(DocsFixtures.MEMBER_ID, STATE, DocsFixtures.WORKSPACE_ID, true)
        }
    }

    @Test
    @WithMockMember
    fun `워크스페이스를 고르지 않고 허락하면 잘못된 요청을 응답한다`() {
        performApprove(" ")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "approveAgentOAuthConsent_BadRequest",
                    resourceDetails = approveResource(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        requestFields(approveRequestFields()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { approveAgentOAuthConsentService(any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `없거나 끝났거나 남의 인가 요청을 허락하면 찾을 수 없다고 응답한다`() {
        every { approveAgentOAuthConsentService(any(), any(), any(), any()) } throws
            AgentOAuthRequestNotFoundException()

        performApprove(DocsFixtures.WORKSPACE_ID)
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_OAUTH_REQUEST_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "approveAgentOAuthConsent_AgentOAuthRequestNotFoundException",
                    resourceDetails = approveResource(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        requestFields(approveRequestFields()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `멤버가 아닌 워크스페이스로 허락하면 워크스페이스를 찾을 수 없다고 응답한다`() {
        every { approveAgentOAuthConsentService(any(), any(), any(), any()) } throws WorkspaceNotFoundException()

        performApprove(DocsFixtures.WORKSPACE_ID)
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "approveAgentOAuthConsent_WorkspaceNotFoundException",
                    resourceDetails = approveResource(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        requestFields(approveRequestFields()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `외부 에이전트가 꺼진 워크스페이스로 허락하면 막혀 있다고 응답하고 요청은 남는다`() {
        every { approveAgentOAuthConsentService(any(), any(), any(), any()) } throws AgentAccessDisabledException()

        performApprove(DocsFixtures.WORKSPACE_ID)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("AGENT_ACCESS_DISABLED"))
            .andDo(
                document(
                    identifier = "approveAgentOAuthConsent_AgentAccessDisabledException",
                    resourceDetails = approveResource(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        requestFields(approveRequestFields()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `쓰기 범위를 요청하지 않은 인가에 할 일 변경을 허용하면 잘못된 요청을 응답한다`() {
        every { approveAgentOAuthConsentService(any(), any(), any(), any()) } throws
            AgentOAuthWriteScopeNotRequestedException()

        performApprove(DocsFixtures.WORKSPACE_ID, allowTaskChanges = true)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "approveAgentOAuthConsent_AgentOAuthWriteScopeNotRequestedException",
                    resourceDetails = approveResource(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        requestFields(approveRequestFields()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `거절하면 아무것도 만들지 않고 거절을 실은 돌아갈 주소를 돌려준다`() {
        every { denyAgentOAuthConsentService(DocsFixtures.MEMBER_ID, STATE) } returns DENIED_REDIRECT

        performDeny()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.redirectUri").value(DENIED_REDIRECT))
            .andDo(
                document(
                    identifier = "denyAgentOAuthConsent_Success",
                    resourceDetails = denyResource(Schema("AgentOAuthConsentRedirectResponse")),
                    snippets = arrayOf(
                        requestFields(denyRequestFields()),
                        responseFields(redirectFields("`error=access_denied` 와 에이전트의 state 를 실은", DENIED_REDIRECT)),
                    ),
                ),
            )

        verify(exactly = 1) { denyAgentOAuthConsentService(DocsFixtures.MEMBER_ID, STATE) }
    }

    @Test
    @WithMockMember
    fun `없거나 끝났거나 남의 인가 요청을 거절하면 찾을 수 없다고 응답한다`() {
        every { denyAgentOAuthConsentService(any(), any()) } throws AgentOAuthRequestNotFoundException()

        performDeny()
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_OAUTH_REQUEST_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "denyAgentOAuthConsent_AgentOAuthRequestNotFoundException",
                    resourceDetails = denyResource(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        requestFields(denyRequestFields()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun performGet() = mockMvc.perform(
        get("/v1/agent-oauth/consent").queryParam("state", STATE).accept(MediaType.APPLICATION_JSON),
    )

    private fun performApprove(workspaceId: String, allowTaskChanges: Boolean? = null) = mockMvc.perform(
        post("/v1/agent-oauth/consent/approve")
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(
                objectMapper.writeValueAsString(
                    mapOf("state" to STATE, "workspaceId" to workspaceId, "allowTaskChanges" to allowTaskChanges)
                        .filterValues { it != null },
                ),
            ),
    )

    private fun performDeny() = mockMvc.perform(
        post("/v1/agent-oauth/consent/deny")
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(mapOf("state" to STATE))),
    )

    private fun getResource(responseSchema: Schema) = resourceDetails()
        .tag(TAG)
        .summary("외부 에이전트 연결 동의 요청 조회")
        .description(
            "동의 화면 주소에 실려 온 state 로, 나를 기다리는 외부 에이전트 인가 요청을 조회한다. 없는 요청·이미 끝난 요청·" +
                "다른 사람의 요청은 모두 같은 404 다. OAuth 가 켜진 환경에만 있다.",
        )
        .responseSchema(responseSchema)

    private fun approveResource(responseSchema: Schema) = resourceDetails()
        .tag(TAG)
        .summary("외부 에이전트 연결 허락")
        .description(
            "고른 워크스페이스로 위임을 새로 만들고 인가 코드를 발급한다. 허락할 때마다 연결이 하나씩 생긴다. 맡긴 사람이 그 " +
                "워크스페이스의 멤버여야 한다. 응답의 주소로 브라우저를 보내면 에이전트가 연결을 마친다.",
        )
        .requestSchema(Schema("ApproveAgentOAuthConsentRequest"))
        .responseSchema(responseSchema)

    private fun denyResource(responseSchema: Schema) = resourceDetails()
        .tag(TAG)
        .summary("외부 에이전트 연결 거절")
        .description("인가 요청을 거절한다. 아무것도 만들지 않는다. 응답의 주소로 브라우저를 보내면 에이전트가 거절을 받는다.")
        .requestSchema(Schema("DenyAgentOAuthConsentRequest"))
        .responseSchema(responseSchema)

    private fun stateParameter() = parameterWithName("state")
        .description("동의 화면 주소(`/oauth/consent?state=…`)에 실려 온 값 그대로")
        .docsParameter(example = STATE)

    private fun stateField() = fieldWithPath("state")
        .description("동의 화면 주소(`/oauth/consent?state=…`)에 실려 온 값 그대로")
        .docsField(JsonFieldType.STRING, example = STATE, minLength = 1)

    private fun approveRequestFields(): List<FieldDescriptor> = listOf(
        stateField(),
        tsidField("workspaceId", "맡길 워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID),
        fieldWithPath("allowTaskChanges")
            .description(
                "에이전트가 내 이름으로 할 일을 만들고 고쳐도 되는가. 안 보내면 거짓이고 읽기만 허락한다. 참이면 쓰기 범위" +
                    "(`mcp:write`)도 허락한다 — 에이전트가 그 범위를 요청하지 않았으면 400 이다",
            )
            .docsField(JsonFieldType.BOOLEAN, optional = true, example = true),
    )

    private fun denyRequestFields(): List<FieldDescriptor> = listOf(stateField())

    private fun redirectFields(what: String, example: String): List<FieldDescriptor> =
        AppResponseDocumentation.successResponseFields(
            fieldWithPath("data.redirectUri")
                .description("$what 에이전트의 돌아갈 주소. 브라우저를 이 주소로 보낸다")
                .docsField(JsonFieldType.STRING, example = example),
        )

    private fun pending() = PendingAgentOAuthConsent(
        state = STATE,
        authorizationId = "0f6c4f1e-6b8a-4c55-9a77-3c1f2d9e8b10",
        registeredClientId = "8d2b7a54-1f0e-4c3a-b6d9-2e5f7a8c9b01",
        clientId = "CtH-od-kweF28aFEedOlHnU5ntH3XSC5vUzp51k-p_k",
        clientName = CLIENT_NAME,
        redirectHost = REDIRECT_HOST,
        scopes = AgentOAuthScopes.ALL,
    )

    companion object {
        private const val TAG = "AgentOAuthConsent"
        private const val STATE = "hT3k9QxV2bLmZ8rN1cYwP5sD7fG0jA4eUoK6iEqR-tw="
        private const val CLIENT_NAME = "Claude Code (heymoa)"
        private const val REDIRECT_HOST = "localhost"
        private const val APPROVED_REDIRECT = "http://localhost:63573/callback?code=Xq3vN8sL&state=agent-state"
        private const val DENIED_REDIRECT = "http://localhost:63573/callback?error=access_denied&state=agent-state"
    }
}
