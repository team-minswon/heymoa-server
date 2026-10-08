package com.heymoa.agentdelegation.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.agentdelegation.application.ChangeWorkspaceAgentAccessService
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class WorkspaceAgentAccessControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var changeWorkspaceAgentAccessService: ChangeWorkspaceAgentAccessService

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
    }
}
