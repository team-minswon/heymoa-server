package com.heymoa.agentdelegation.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.agentdelegation.application.ChangeWorkspaceAgentAccessService
import com.heymoa.agentdelegation.application.GetWorkspaceAgentDelegationsService
import com.heymoa.agentdelegation.application.RevokeWorkspaceAgentDelegationService
import com.heymoa.agentdelegation.application.dto.WorkspaceAgentDelegationProjection
import com.heymoa.agentdelegation.application.exception.AgentDelegationNotFoundException
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class WorkspaceAgentAccessControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var changeWorkspaceAgentAccessService: ChangeWorkspaceAgentAccessService

    @Autowired
    private lateinit var getWorkspaceAgentDelegationsService: GetWorkspaceAgentDelegationsService

    @Autowired
    private lateinit var revokeWorkspaceAgentDelegationService: RevokeWorkspaceAgentDelegationService

    @Test
    @WithMockMember
    fun `워크스페이스의 외부 에이전트 연결을 끈다`() {
        every { changeWorkspaceAgentAccessService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID, false) } returns
            Unit

        performChange("""{"allowed":false}""")
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "changeWorkspaceAgentAccess_Success",
                    resourceDetails = changeResource(),
                    snippets = arrayOf(pathParameters(workspaceIdParameter()), requestFields(allowedField())),
                ),
            )

        verify(exactly = 1) {
            changeWorkspaceAgentAccessService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID, false)
        }
    }

    @Test
    @WithMockMember
    fun `허용 여부를 빠뜨리면 잘못된 요청을 응답한다`() {
        performChange("{}")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(documentError("changeWorkspaceAgentAccess_BadRequest", documentsRequest = false))

        verify(exactly = 0) { changeWorkspaceAgentAccessService(any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `ADMIN 이 아니면 권한이 없다고 응답한다`() {
        every { changeWorkspaceAgentAccessService(any(), any(), any()) } throws WorkspaceAccessDeniedException()

        performChange("""{"allowed":false}""")
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(documentError("changeWorkspaceAgentAccess_WorkspaceAccessDeniedException"))
    }

    @Test
    @WithMockMember
    fun `멤버가 아닌 워크스페이스면 찾을 수 없다고 응답한다`() {
        every { changeWorkspaceAgentAccessService(any(), any(), any()) } throws WorkspaceNotFoundException()

        performChange("""{"allowed":false}""")
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(documentError("changeWorkspaceAgentAccess_WorkspaceNotFoundException"))
    }

    @Test
    @WithMockMember
    fun `워크스페이스의 살아 있는 외부 에이전트 연결을 사용 내역 없이 조회한다`() {
        every { getWorkspaceAgentDelegationsService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID) } returns
            listOf(
                WorkspaceAgentDelegationProjection(
                    delegationId = DELEGATION_ID,
                    name = "Claude Code",
                    credentialKind = AgentCredentialKind.OAUTH,
                    allowsTaskChanges = false,
                    userId = DocsFixtures.OTHER_MEMBER_ID,
                    userName = DELEGATOR_NAME,
                    createdAt = CREATED_AT,
                    lastUsedAt = LAST_USED_AT,
                ),
            )

        performList()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.delegations[0].delegationId").value(DELEGATION_ID))
            .andExpect(jsonPath("$.data.delegations[0].tokenHint").doesNotExist())
            .andDo(
                document(
                    identifier = "getWorkspaceAgentDelegations_Success",
                    resourceDetails = listResource().responseSchema(Schema("WorkspaceAgentDelegationsResponse")),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.delegations")
                                    .description("살아 있는 연결 목록. 연결 시각 최근 것부터")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.delegations[].delegationId", "연결의 13자리 TSID", DELEGATION_ID),
                                fieldWithPath("data.delegations[].name")
                                    .description(
                                        "연결 이름. 개인 토큰은 맡긴 사람이 지은 이름, OAuth 는 에이전트가 스스로 등록한 이름이다",
                                    )
                                    .docsField(JsonFieldType.STRING, example = "Claude Code"),
                                fieldWithPath("data.delegations[].allowTaskChanges")
                                    .description("에이전트가 할 일을 만들고 고쳐도 되는가. 연결할 때 맡긴 사람이 정했다")
                                    .docsField(JsonFieldType.BOOLEAN, example = false),
                                fieldWithPath("data.delegations[].credentialKind")
                                    .description("연결 자격 종류. 개인 토큰으로 만든 연결과 OAuth 동의로 만든 연결이 있다")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = AgentCredentialKind.entries.map { it.name },
                                        example = AgentCredentialKind.OAUTH.name,
                                    ),
                                tsidField(
                                    "data.delegations[].userId",
                                    "맡긴 사람의 13자리 TSID",
                                    DocsFixtures.OTHER_MEMBER_ID,
                                ),
                                fieldWithPath("data.delegations[].userName")
                                    .description("맡긴 사람 이름")
                                    .docsField(JsonFieldType.STRING, example = DELEGATOR_NAME),
                                instantField("data.delegations[].createdAt", "연결을 만든 시각"),
                                instantField(
                                    "data.delegations[].lastUsedAt",
                                    "마지막으로 쓴 시각. 한 시간 단위로만 갱신된다. 쓴 적이 없으면 null",
                                    nullable = true,
                                ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `ADMIN 이 아니면 연결 목록을 볼 수 없다`() {
        every { getWorkspaceAgentDelegationsService(any(), any()) } throws WorkspaceAccessDeniedException()

        performList()
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(documentListError("getWorkspaceAgentDelegations_WorkspaceAccessDeniedException"))
    }

    @Test
    @WithMockMember
    fun `멤버가 아닌 워크스페이스의 연결 목록은 찾을 수 없다고 응답한다`() {
        every { getWorkspaceAgentDelegationsService(any(), any()) } throws WorkspaceNotFoundException()

        performList()
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(documentListError("getWorkspaceAgentDelegations_WorkspaceNotFoundException"))
    }

    @Test
    @WithMockMember
    fun `워크스페이스의 외부 에이전트 연결 하나를 끊는다`() {
        every {
            revokeWorkspaceAgentDelegationService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID, DELEGATION_ID)
        } returns Unit

        performRevoke()
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "revokeWorkspaceAgentDelegation_Success",
                    resourceDetails = revokeResource(),
                    snippets = arrayOf(pathParameters(workspaceIdParameter(), delegationIdParameter())),
                ),
            )

        verify(exactly = 1) {
            revokeWorkspaceAgentDelegationService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID, DELEGATION_ID)
        }
    }

    @Test
    @WithMockMember
    fun `없거나 다른 워크스페이스의 연결을 끊으면 찾을 수 없다고 응답한다`() {
        every { revokeWorkspaceAgentDelegationService(any(), any(), any()) } throws AgentDelegationNotFoundException()

        performRevoke()
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_DELEGATION_NOT_FOUND"))
            .andDo(documentRevokeError("revokeWorkspaceAgentDelegation_AgentDelegationNotFoundException"))
    }

    @Test
    @WithMockMember
    fun `ADMIN 이 아니면 연결을 끊을 수 없다`() {
        every { revokeWorkspaceAgentDelegationService(any(), any(), any()) } throws WorkspaceAccessDeniedException()

        performRevoke()
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(documentRevokeError("revokeWorkspaceAgentDelegation_WorkspaceAccessDeniedException"))
    }

    @Test
    @WithMockMember
    fun `멤버가 아닌 워크스페이스의 연결을 끊으면 워크스페이스를 찾을 수 없다고 응답한다`() {
        every { revokeWorkspaceAgentDelegationService(any(), any(), any()) } throws WorkspaceNotFoundException()

        performRevoke()
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(documentRevokeError("revokeWorkspaceAgentDelegation_WorkspaceNotFoundException"))
    }

    private fun performList() = mockMvc.perform(
        get(
            "/v1/workspaces/{workspaceId}/agent-delegations",
            DocsFixtures.WORKSPACE_ID,
        ).accept(MediaType.APPLICATION_JSON),
    )

    private fun documentListError(identifier: String) = document(
        identifier = identifier,
        resourceDetails = listResource().responseSchema(Schema("AppErrorResponse")),
        snippets = arrayOf(
            pathParameters(workspaceIdParameter()),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun documentRevokeError(identifier: String) = document(
        identifier = identifier,
        resourceDetails = revokeResource().responseSchema(Schema("AppErrorResponse")),
        snippets = arrayOf(
            pathParameters(workspaceIdParameter(), delegationIdParameter()),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun performRevoke() = mockMvc.perform(
        delete(
            "/v1/workspaces/{workspaceId}/agent-delegations/{delegationId}",
            DocsFixtures.WORKSPACE_ID,
            DELEGATION_ID,
        ),
    )

    private fun listResource() = resourceDetails()
        .tag(TAG)
        .summary("워크스페이스 외부 에이전트 연결 목록")
        .description(
            "워크스페이스 ADMIN 이 그 워크스페이스에 살아 있는(회수·만료되지 않은) 연결을 누가 맡겼든 본다. " +
                "토큰 앞자리·사용 내역·만료 시각은 나가지 않는다.",
        )

    private fun revokeResource() = resourceDetails()
        .tag(TAG)
        .summary("워크스페이스 외부 에이전트 연결 끊기")
        .description(
            "워크스페이스 ADMIN 이 연결 하나를 끊는다(회수 사유 ADMIN). 살아 있는 연결만 끊고, 이미 회수됐거나 만료된 연결은 " +
                "바꾸지 않고 성공한다. 다른 워크스페이스의 연결은 없는 연결과 같다.",
        )

    private fun delegationIdParameter() = tsidParameter("delegationId", "끊을 연결의 13자리 TSID", DELEGATION_ID)

    private fun performChange(body: String) = mockMvc.perform(
        put("/v1/workspaces/{workspaceId}/agent-access", DocsFixtures.WORKSPACE_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body),
    )

    /** 빠뜨린 요청은 본문에 `allowed` 가 없어 요청 필드를 문서화하지 않는다 — optional 로 적으면 계약에서 선택 필드가 된다. */
    private fun documentError(identifier: String, documentsRequest: Boolean = true) = document(
        identifier = identifier,
        resourceDetails = changeResource().responseSchema(Schema("AppErrorResponse")),
        snippets = listOfNotNull(
            pathParameters(workspaceIdParameter()),
            requestFields(allowedField()).takeIf { documentsRequest },
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ).toTypedArray(),
    )

    private fun changeResource() = resourceDetails()
        .tag(TAG)
        .summary("워크스페이스 외부 에이전트 연결 켜기·끄기")
        .description(
            "워크스페이스 ADMIN 이 외부 에이전트 연결을 켜고 끈다. 끄면 그 워크스페이스에 맡긴 연결을 누가 맡겼든 " +
                "개인 토큰·OAuth 모두 회수하고(회수 사유 AGENT_ACCESS_DISABLED), 꺼진 동안 연결 만들기와 OAuth 허락은 " +
                "403 AGENT_ACCESS_DISABLED 다. 다시 켜도 회수된 연결은 되살아나지 않는다. 같은 값을 다시 보내도 성공한다.",
        )
        .requestSchema(Schema("ChangeWorkspaceAgentAccessRequest"))

    private fun workspaceIdParameter() = tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID)

    private fun allowedField() = fieldWithPath("allowed")
        .description("외부 에이전트 연결을 허용할지. false 면 지금 연결을 모두 끊는다")
        .docsField(JsonFieldType.BOOLEAN, example = false)

    companion object {
        private const val TAG = "AgentDelegation"
        private const val DELEGATION_ID = "0HZX2K7M9Q4BD"
        private const val DELEGATOR_NAME = "김팀원"
        private val CREATED_AT = Instant.parse("2026-10-01T09:00:00Z")
        private val LAST_USED_AT = Instant.parse("2026-10-07T09:00:00Z")
    }
}
