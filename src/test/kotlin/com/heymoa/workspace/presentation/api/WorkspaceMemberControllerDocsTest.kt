package com.heymoa.workspace.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.GetWorkspaceMembersService
import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(WorkspaceMemberController::class)
class WorkspaceMemberControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var getWorkspaceMembersService: GetWorkspaceMembersService

    @Test
    @WithMockMember
    fun `워크스페이스 멤버 목록을 조회한다`() {
        every { getWorkspaceMembersService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) } returns listOf(
            WorkspaceMemberProjection(
                userId = DocsFixtures.MEMBER_ID,
                name = DocsFixtures.MEMBER_NAME,
                email = DocsFixtures.MEMBER_EMAIL,
                image = "https://cdn.heymoa.com/profiles/member.png",
                role = WorkspaceMemberRole.ADMIN,
                joinedAt = DocsFixtures.OCCURRED_AT,
            ),
        )

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/members", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.members[0].userId").value(DocsFixtures.MEMBER_ID))
            .andExpect(jsonPath("$.data.members[0].role").value("ADMIN"))
            .andDo(
                document(
                    identifier = "getWorkspaceMembers_Success",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 목록 조회")
                        .description("워크스페이스의 멤버를 가입순으로 조회한다. 멤버만 조회할 수 있다.")
                        .responseSchema(Schema("WorkspaceMemberListResponse")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "조회할 워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.members")
                                    .description("멤버 목록. 가입순 정렬")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.members[].userId", "멤버 사용자 식별자", DocsFixtures.MEMBER_ID),
                                fieldWithPath("data.members[].name")
                                    .description("멤버 이름")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_NAME),
                                fieldWithPath("data.members[].email")
                                    .description("멤버 이메일")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = DocsFixtures.MEMBER_EMAIL,
                                        format = "email",
                                    ),
                                fieldWithPath("data.members[].image")
                                    .description("멤버 프로필 이미지 URL. 등록되지 않은 경우 null")
                                    .docsField(
                                        type = JsonFieldType.STRING,
                                        nullable = true,
                                        example = "https://cdn.heymoa.com/profiles/member.png",
                                        format = "uri",
                                    ),
                                fieldWithPath("data.members[].role")
                                    .description("워크스페이스 역할")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "ADMIN",
                                        enumValues = WorkspaceMemberRole.entries.map { it.name },
                                    ),
                                instantField("data.members[].joinedAt", "워크스페이스 가입 시각"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getWorkspaceMembersService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    fun `인증 정보가 없으면 멤버 목록 요청을 거부한다`() {
        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/members", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
            .andDo(
                document(
                    identifier = "getWorkspaceMembers_Unauthorized",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 목록 조회")
                        .description("워크스페이스의 멤버를 가입순으로 조회한다. 멤버만 조회할 수 있다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { getWorkspaceMembersService(any(), any()) }
    }

    @Test
    @WithMockMember
    fun `멤버가 아니면 워크스페이스를 찾을 수 없다`() {
        every {
            getWorkspaceMembersService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID)
        } throws WorkspaceNotFoundException()

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/members", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getWorkspaceMembers_WorkspaceNotFoundException",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 목록 조회")
                        .description("워크스페이스의 멤버를 가입순으로 조회한다. 멤버만 조회할 수 있다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { getWorkspaceMembersService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `워크스페이스 ID 형식이 잘못되면 멤버 목록 요청을 거부한다`() {
        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/members", "short-id")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "getWorkspaceMembers_BadRequest",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 목록 조회")
                        .description("워크스페이스의 멤버를 가입순으로 조회한다. 멤버만 조회할 수 있다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { getWorkspaceMembersService(any(), any()) }
    }
}
