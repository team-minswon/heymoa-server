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
import com.heymoa.workspace.application.ChangeWorkspaceMemberRoleService
import com.heymoa.workspace.application.GetWorkspaceMembersService
import com.heymoa.workspace.application.LeaveWorkspaceService
import com.heymoa.workspace.application.RemoveWorkspaceMemberService
import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.application.exception.LastWorkspaceAdminException
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(WorkspaceMemberController::class)
class WorkspaceMemberControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var getWorkspaceMembersService: GetWorkspaceMembersService

    @MockkBean
    private lateinit var changeWorkspaceMemberRoleService: ChangeWorkspaceMemberRoleService

    @MockkBean
    private lateinit var removeWorkspaceMemberService: RemoveWorkspaceMemberService

    @MockkBean
    private lateinit var leaveWorkspaceService: LeaveWorkspaceService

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

    @Test
    @WithMockMember
    fun `멤버의 역할을 바꾼다`() {
        every {
            changeWorkspaceMemberRoleService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.MEMBER_ID,
                DocsFixtures.OTHER_MEMBER_ID,
                WorkspaceMemberRole.ADMIN,
            )
        } returns Unit

        mockMvc.perform(
            patch(
                "/v1/workspaces/{workspaceId}/members/{userId}",
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.OTHER_MEMBER_ID,
            )
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"role":"ADMIN"}"""),
        )
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "changeWorkspaceMemberRole_Success",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 역할 변경")
                        .description("멤버의 역할을 ADMIN·MEMBER로 바꾼다. ADMIN만 호출할 수 있고, 마지막 ADMIN은 강등할 수 없다.")
                        .requestSchema(Schema("ChangeWorkspaceMemberRoleRequest")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                            tsidParameter("userId", "역할을 바꿀 멤버의 사용자 식별자", DocsFixtures.OTHER_MEMBER_ID),
                        ),
                        requestFields(
                            fieldWithPath("role")
                                .description("바꿀 역할")
                                .docsField(
                                    JsonFieldType.STRING,
                                    example = "ADMIN",
                                    enumValues = WorkspaceMemberRole.entries.map { it.name },
                                ),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            changeWorkspaceMemberRoleService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.MEMBER_ID,
                DocsFixtures.OTHER_MEMBER_ID,
                WorkspaceMemberRole.ADMIN,
            )
        }
    }

    @Test
    @WithMockMember
    fun `마지막 관리자는 강등할 수 없다`() {
        every {
            changeWorkspaceMemberRoleService(any(), any(), any(), any())
        } throws LastWorkspaceAdminException()

        mockMvc.perform(
            patch("/v1/workspaces/{workspaceId}/members/{userId}", DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"role":"MEMBER"}"""),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("LAST_WORKSPACE_ADMIN"))
            .andDo(
                document(
                    identifier = "changeWorkspaceMemberRole_LastWorkspaceAdminException",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 역할 변경")
                        .description("멤버의 역할을 ADMIN·MEMBER로 바꾼다. ADMIN만 호출할 수 있고, 마지막 ADMIN은 강등할 수 없다.")
                        .requestSchema(Schema("ChangeWorkspaceMemberRoleRequest"))
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `관리자가 아니면 역할을 바꿀 수 없다`() {
        every {
            changeWorkspaceMemberRoleService(any(), any(), any(), any())
        } throws WorkspaceAccessDeniedException()

        mockMvc.perform(
            patch(
                "/v1/workspaces/{workspaceId}/members/{userId}",
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.OTHER_MEMBER_ID,
            )
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"role":"ADMIN"}"""),
        )
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(
                document(
                    identifier = "changeWorkspaceMemberRole_Forbidden",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 역할 변경")
                        .description("멤버의 역할을 ADMIN·MEMBER로 바꾼다. ADMIN만 호출할 수 있고, 마지막 ADMIN은 강등할 수 없다.")
                        .requestSchema(Schema("ChangeWorkspaceMemberRoleRequest"))
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `역할 값이 잘못되면 역할 변경 요청을 거부한다`() {
        mockMvc.perform(
            patch(
                "/v1/workspaces/{workspaceId}/members/{userId}",
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.OTHER_MEMBER_ID,
            )
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"role":"OWNER"}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "changeWorkspaceMemberRole_BadRequest",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 역할 변경")
                        .description("멤버의 역할을 ADMIN·MEMBER로 바꾼다. ADMIN만 호출할 수 있고, 마지막 ADMIN은 강등할 수 없다.")
                        .requestSchema(Schema("ChangeWorkspaceMemberRoleRequest"))
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { changeWorkspaceMemberRoleService(any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `멤버를 추방한다`() {
        every {
            removeWorkspaceMemberService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.MEMBER_ID,
                DocsFixtures.OTHER_MEMBER_ID,
            )
        } returns Unit

        mockMvc.perform(
            delete(
                "/v1/workspaces/{workspaceId}/members/{userId}",
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.OTHER_MEMBER_ID,
            ),
        )
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "removeWorkspaceMember_Success",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 추방")
                        .description("멤버를 워크스페이스에서 내보낸다. ADMIN만 호출할 수 있고, 자기 자신은 대상이 될 수 없다."),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                            tsidParameter("userId", "내보낼 멤버의 사용자 식별자", DocsFixtures.OTHER_MEMBER_ID),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            removeWorkspaceMemberService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.MEMBER_ID,
                DocsFixtures.OTHER_MEMBER_ID,
            )
        }
    }

    @Test
    @WithMockMember
    fun `멤버가 아닌 대상은 추방할 수 없다`() {
        every {
            removeWorkspaceMemberService(any(), any(), any())
        } throws WorkspaceMemberNotFoundException()

        mockMvc.perform(
            delete(
                "/v1/workspaces/{workspaceId}/members/{userId}",
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.OTHER_MEMBER_ID,
            ),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_MEMBER_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "removeWorkspaceMember_WorkspaceMemberNotFoundException",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 추방")
                        .description("멤버를 워크스페이스에서 내보낸다. ADMIN만 호출할 수 있고, 자기 자신은 대상이 될 수 없다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `자기 자신은 추방할 수 없다`() {
        every {
            removeWorkspaceMemberService(any(), any(), any())
        } throws IllegalArgumentException("자기 자신은 추방할 수 없습니다. 나가기를 사용하세요.")

        mockMvc.perform(
            delete("/v1/workspaces/{workspaceId}/members/{userId}", DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "removeWorkspaceMember_BadRequest",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 추방")
                        .description("멤버를 워크스페이스에서 내보낸다. ADMIN만 호출할 수 있고, 자기 자신은 대상이 될 수 없다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `워크스페이스를 나간다`() {
        every { leaveWorkspaceService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) } returns Unit

        mockMvc.perform(delete("/v1/workspaces/{workspaceId}/members/me", DocsFixtures.WORKSPACE_ID))
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "leaveWorkspace_Success",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 나가기")
                        .description("본인이 워크스페이스에서 나간다. 마지막 ADMIN은 나갈 수 없다."),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "나갈 워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { leaveWorkspaceService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `마지막 관리자는 나갈 수 없다`() {
        every { leaveWorkspaceService(any(), any()) } throws LastWorkspaceAdminException()

        mockMvc.perform(delete("/v1/workspaces/{workspaceId}/members/me", DocsFixtures.WORKSPACE_ID))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("LAST_WORKSPACE_ADMIN"))
            .andDo(
                document(
                    identifier = "leaveWorkspace_LastWorkspaceAdminException",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 나가기")
                        .description("본인이 워크스페이스에서 나간다. 마지막 ADMIN은 나갈 수 없다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }
}
