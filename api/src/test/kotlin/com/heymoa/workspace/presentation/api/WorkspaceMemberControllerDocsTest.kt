package com.heymoa.workspace.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.ResourceSnippetDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.shared.application.exception.RecordingInProgressException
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
import com.heymoa.workspace.application.RenameWorkspaceMemberService
import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.application.exception.LastWorkspaceAdminException
import com.heymoa.workspace.application.exception.SelfRemovalNotAllowedException
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceNameMismatchException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class WorkspaceMemberControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var getWorkspaceMembersService: GetWorkspaceMembersService

    @Autowired
    private lateinit var changeWorkspaceMemberRoleService: ChangeWorkspaceMemberRoleService

    @Autowired
    private lateinit var removeWorkspaceMemberService: RemoveWorkspaceMemberService

    @Autowired
    private lateinit var leaveWorkspaceService: LeaveWorkspaceService

    @Autowired
    private lateinit var renameWorkspaceMemberService: RenameWorkspaceMemberService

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
                displayName = DocsFixtures.MEMBER_NAME,
                accountName = ACCOUNT_NAME,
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
                    resourceDetails = getMembersResource("WorkspaceMemberListResponse"),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "조회할 워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.members")
                                    .description("멤버 목록. 가입순 정렬")
                                    .docsField(JsonFieldType.ARRAY),
                                *memberFields("data.members[]"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getWorkspaceMembersService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `멤버의 표시 이름을 바꾸고 바뀐 멤버를 돌려준다`() {
        every {
            renameWorkspaceMemberService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.MEMBER_ID,
                DocsFixtures.OTHER_MEMBER_ID,
                DocsFixtures.MEMBER_NAME,
            )
        } returns WorkspaceMemberProjection(
            userId = DocsFixtures.OTHER_MEMBER_ID,
            name = DocsFixtures.MEMBER_NAME,
            email = DocsFixtures.MEMBER_EMAIL,
            image = "https://cdn.heymoa.com/profiles/member.png",
            role = WorkspaceMemberRole.MEMBER,
            joinedAt = DocsFixtures.OCCURRED_AT,
            displayName = DocsFixtures.MEMBER_NAME,
            accountName = ACCOUNT_NAME,
        )

        performRename(renameBody(DocsFixtures.MEMBER_NAME))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.name").value(DocsFixtures.MEMBER_NAME))
            .andExpect(jsonPath("$.data.displayName").value(DocsFixtures.MEMBER_NAME))
            .andExpect(jsonPath("$.data.accountName").value(ACCOUNT_NAME))
            .andDo(
                document(
                    identifier = "renameWorkspaceMember_Success",
                    resourceDetails = renameResource("WorkspaceMemberResponse"),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                            tsidParameter("userId", "이름을 바꿀 멤버의 사용자 식별자", DocsFixtures.OTHER_MEMBER_ID),
                        ),
                        requestFields(
                            fieldWithPath("displayName")
                                .description(
                                    "이 워크스페이스에서 보일 이름. 앞뒤 공백을 지우고 1~${WorkspaceMember.MAX_DISPLAY_NAME_LENGTH}자. " +
                                        "null 이나 빈 값이면 표시 이름을 지워 계정 이름으로 되돌린다",
                                )
                                .docsField(
                                    JsonFieldType.STRING,
                                    nullable = true,
                                    example = DocsFixtures.MEMBER_NAME,
                                    maxLength = WorkspaceMember.MAX_DISPLAY_NAME_LENGTH,
                                ),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*memberFields("data")).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `상한을 넘는 표시 이름은 서비스에 닿기 전에 거절한다`() {
        performRename(renameBody("가".repeat(WorkspaceMember.MAX_DISPLAY_NAME_LENGTH + 1)))
            .andExpect(status().isBadRequest)
            .andDo(errorDocument("renameWorkspaceMember_BadRequest", renameResource()))

        verify(exactly = 0) { renameWorkspaceMemberService(any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `ADMIN 이 아니면 다른 멤버의 이름을 바꿀 수 없다`() {
        every { renameWorkspaceMemberService(any(), any(), any(), any()) } throws WorkspaceAccessDeniedException()

        performRename(renameBody(DocsFixtures.MEMBER_NAME))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(errorDocument("renameWorkspaceMember_Forbidden", renameResource()))
    }

    @Test
    @WithMockMember
    fun `멤버가 아닌 사람의 이름은 바꿀 수 없다`() {
        every { renameWorkspaceMemberService(any(), any(), any(), any()) } throws WorkspaceMemberNotFoundException()

        performRename(renameBody(DocsFixtures.MEMBER_NAME))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_MEMBER_NOT_FOUND"))
            .andDo(errorDocument("renameWorkspaceMember_WorkspaceMemberNotFoundException", renameResource()))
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
            .andDo(errorDocument("getWorkspaceMembers_WorkspaceNotFoundException", getMembersResource()))

        verify(exactly = 1) { getWorkspaceMembersService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) }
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
                    resourceDetails = changeRoleResource(),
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
    fun `멤버가 아닌 대상의 역할은 바꿀 수 없다`() {
        every {
            changeWorkspaceMemberRoleService(any(), any(), any(), any())
        } throws WorkspaceMemberNotFoundException()

        mockMvc.perform(
            patch(
                "/v1/workspaces/{workspaceId}/members/{userId}",
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.OTHER_MEMBER_ID,
            )
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"role":"ADMIN"}"""),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_MEMBER_NOT_FOUND"))
            .andDo(
                errorDocument(
                    "changeWorkspaceMemberRole_WorkspaceMemberNotFoundException",
                    changeRoleResource(),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `멤버가 아니면 역할 변경 시 워크스페이스를 찾을 수 없다`() {
        every {
            changeWorkspaceMemberRoleService(any(), any(), any(), any())
        } throws WorkspaceNotFoundException()

        mockMvc.perform(
            patch(
                "/v1/workspaces/{workspaceId}/members/{userId}",
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.OTHER_MEMBER_ID,
            )
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"role":"ADMIN"}"""),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(errorDocument("changeWorkspaceMemberRole_WorkspaceNotFoundException", changeRoleResource()))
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
            .andDo(errorDocument("changeWorkspaceMemberRole_LastWorkspaceAdminException", changeRoleResource()))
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
            .andDo(errorDocument("changeWorkspaceMemberRole_Forbidden", changeRoleResource()))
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
            .andDo(errorDocument("changeWorkspaceMemberRole_BadRequest", changeRoleResource()))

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
                    resourceDetails = removeMemberResource(),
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
                errorDocument(
                    "removeWorkspaceMember_WorkspaceMemberNotFoundException",
                    removeMemberResource(),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `관리자가 아니면 멤버를 추방할 수 없다`() {
        every {
            removeWorkspaceMemberService(any(), any(), any())
        } throws WorkspaceAccessDeniedException()

        mockMvc.perform(
            delete(
                "/v1/workspaces/{workspaceId}/members/{userId}",
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.OTHER_MEMBER_ID,
            ),
        )
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(errorDocument("removeWorkspaceMember_Forbidden", removeMemberResource()))
    }

    @Test
    @WithMockMember
    fun `멤버가 아니면 추방 시 워크스페이스를 찾을 수 없다`() {
        every {
            removeWorkspaceMemberService(any(), any(), any())
        } throws WorkspaceNotFoundException()

        mockMvc.perform(
            delete(
                "/v1/workspaces/{workspaceId}/members/{userId}",
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.OTHER_MEMBER_ID,
            ),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(errorDocument("removeWorkspaceMember_WorkspaceNotFoundException", removeMemberResource()))
    }

    @Test
    @WithMockMember
    fun `자기 자신은 추방할 수 없다`() {
        every {
            removeWorkspaceMemberService(any(), any(), any())
        } throws SelfRemovalNotAllowedException()

        mockMvc.perform(
            delete("/v1/workspaces/{workspaceId}/members/{userId}", DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(errorDocument("removeWorkspaceMember_BadRequest", removeMemberResource()))
    }

    @Test
    @WithMockMember
    fun `워크스페이스를 나간다`() {
        every {
            leaveWorkspaceService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_NAME)
        } returns Unit

        mockMvc.perform(leaveRequest())
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "leaveWorkspace_Success",
                    resourceDetails = leaveWorkspaceResource(),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "나갈 워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                        ),
                        requestFields(leaveFields()),
                    ),
                ),
            )

        verify(exactly = 1) {
            leaveWorkspaceService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_NAME)
        }
    }

    @Test
    @WithMockMember
    fun `멤버가 아니면 나갈 워크스페이스를 찾을 수 없다`() {
        every { leaveWorkspaceService(any(), any(), any()) } throws WorkspaceNotFoundException()

        mockMvc.perform(leaveRequest())
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(errorDocument("leaveWorkspace_WorkspaceNotFoundException", leaveWorkspaceResource()))
    }

    @Test
    @WithMockMember
    fun `마지막 관리자는 나갈 수 없다`() {
        every { leaveWorkspaceService(any(), any(), any()) } throws LastWorkspaceAdminException()

        mockMvc.perform(leaveRequest())
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("LAST_WORKSPACE_ADMIN"))
            .andDo(errorDocument("leaveWorkspace_LastWorkspaceAdminException", leaveWorkspaceResource()))
    }

    @Test
    @WithMockMember
    fun `확인으로 입력한 이름이 다르면 나가지 않는다`() {
        every { leaveWorkspaceService(any(), any(), any()) } throws WorkspaceNameMismatchException()

        mockMvc.perform(leaveRequest())
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NAME_MISMATCH"))
            .andDo(errorDocument("leaveWorkspace_WorkspaceNameMismatchException", leaveWorkspaceResource()))
    }

    @Test
    @WithMockMember
    fun `이 워크스페이스에서 녹음 중이면 나가지 않는다`() {
        every { leaveWorkspaceService(any(), any(), any()) } throws RecordingInProgressException()

        mockMvc.perform(leaveRequest())
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("RECORDING_IN_PROGRESS"))
            .andDo(errorDocument("leaveWorkspace_RecordingInProgressException", leaveWorkspaceResource()))
    }

    @Test
    @WithMockMember
    fun `이름 없이 나가면 400 이고 나가지 않는다`() {
        mockMvc.perform(
            delete("/v1/workspaces/{workspaceId}/members/me", DocsFixtures.WORKSPACE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"),
        )
            .andExpect(status().isBadRequest)
            .andDo(errorDocument("leaveWorkspace_BadRequest", leaveWorkspaceResource()))

        verify(exactly = 0) { leaveWorkspaceService(any(), any(), any()) }
    }

    private fun leaveRequest() = delete("/v1/workspaces/{workspaceId}/members/me", DocsFixtures.WORKSPACE_ID)
        .contentType(MediaType.APPLICATION_JSON)
        .content("""{"workspaceName":"${DocsFixtures.WORKSPACE_NAME}"}""")

    private fun leaveFields() = fieldWithPath("workspaceName")
        .description("확인으로 입력한 워크스페이스 이름. 지금 이름과 앞뒤 공백만 걷고 정확히 같아야 한다(PRO-69)")
        .docsField(JsonFieldType.STRING, maxLength = 200)

    // 에러 문서는 responseSchema만 AppErrorResponse로 덮어써 성공 케이스와 tag·summary·description·
    // requestSchema를 공유한다. 오퍼레이션마다 한 곳(아래 xxxResource)에서만 선언하므로 "같은
    // operation에서 동일 유지" 규칙이 복붙이 아니라 구조로 지켜진다.
    private fun performRename(body: String) = mockMvc.perform(
        patch(
            "/v1/workspaces/{workspaceId}/members/{userId}/display-name",
            DocsFixtures.WORKSPACE_ID,
            DocsFixtures.OTHER_MEMBER_ID,
        )
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun renameBody(displayName: String) = """{"displayName":"$displayName"}"""

    private fun renameResource(responseSchema: String? = null) = resourceDetails()
        .tag("Workspace Members")
        .summary("워크스페이스 멤버 표시 이름 변경")
        .description(
            "이 워크스페이스에서 보이는 멤버 이름을 바꾼다. 본인은 자기 이름을, ADMIN 은 누구의 이름이든 바꿀 수 있다. " +
                "null 이나 빈 값이면 계정 이름으로 되돌린다. 바뀐 이름은 참석자·화자·담당·에이전트 입력에 곧바로 보이고, " +
                "이미 만들어진 요약 본문은 바뀌지 않는다. 응답은 멤버 목록 항목과 같은 모양이다.",
        )
        .requestSchema(Schema("RenameWorkspaceMemberRequest"))
        .apply { responseSchema?.let { responseSchema(Schema(it)) } }

    private fun memberFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        tsidField("$prefix.userId", "멤버 사용자 식별자", DocsFixtures.MEMBER_ID),
        fieldWithPath("$prefix.name")
            .description("이 워크스페이스에서 보이는 이름. 표시 이름이 있으면 그것, 없으면 계정 이름")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_NAME),
        fieldWithPath("$prefix.displayName")
            .description("워크스페이스가 정한 표시 이름. 정하지 않았으면 null")
            .docsField(JsonFieldType.STRING, nullable = true, example = DocsFixtures.MEMBER_NAME),
        fieldWithPath("$prefix.accountName")
            .description("계정(구글) 이름")
            .docsField(JsonFieldType.STRING, example = ACCOUNT_NAME),
        fieldWithPath("$prefix.email")
            .description("멤버 이메일")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_EMAIL, format = "email"),
        fieldWithPath("$prefix.image")
            .description("멤버 프로필 이미지 URL. 등록되지 않은 경우 null")
            .docsField(
                type = JsonFieldType.STRING,
                nullable = true,
                example = "https://cdn.heymoa.com/profiles/member.png",
                format = "uri",
            ),
        fieldWithPath("$prefix.role")
            .description("워크스페이스 역할")
            .docsField(
                JsonFieldType.STRING,
                example = "ADMIN",
                enumValues = WorkspaceMemberRole.entries.map { it.name },
            ),
        instantField("$prefix.joinedAt", "워크스페이스 가입 시각"),
    )

    private companion object {
        const val ACCOUNT_NAME = "상어"
    }

    private fun errorDocument(identifier: String, resource: ResourceSnippetDetails) = document(
        identifier = identifier,
        resourceDetails = resource.responseSchema(Schema("AppErrorResponse")),
        snippets = arrayOf(
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun getMembersResource(responseSchema: String? = null) = resourceDetails()
        .tag("Workspace Members")
        .summary("워크스페이스 멤버 목록 조회")
        .description("워크스페이스의 멤버를 가입순으로 조회한다. 멤버만 조회할 수 있다.")
        .apply { responseSchema?.let { responseSchema(Schema(it)) } }

    private fun changeRoleResource(responseSchema: String? = null) = resourceDetails()
        .tag("Workspace Members")
        .summary("워크스페이스 멤버 역할 변경")
        .description("멤버의 역할을 ADMIN·MEMBER로 바꾼다. ADMIN만 호출할 수 있고, 마지막 ADMIN은 강등할 수 없다.")
        .requestSchema(Schema("ChangeWorkspaceMemberRoleRequest"))
        .apply { responseSchema?.let { responseSchema(Schema(it)) } }

    private fun removeMemberResource(responseSchema: String? = null) = resourceDetails()
        .tag("Workspace Members")
        .summary("워크스페이스 멤버 추방")
        .description("멤버를 워크스페이스에서 내보낸다. ADMIN만 호출할 수 있고, 자기 자신은 대상이 될 수 없다.")
        .apply { responseSchema?.let { responseSchema(Schema(it)) } }

    private fun leaveWorkspaceResource(responseSchema: String? = null) = resourceDetails()
        .tag("Workspace Members")
        .summary("워크스페이스 나가기")
        .description(
            "본인이 워크스페이스에서 나간다. 마지막 ADMIN은 나갈 수 없다. 확인으로 입력한 워크스페이스 이름을 본문으로 받아 " +
                "지금 이름과 다르면 400 WORKSPACE_NAME_MISMATCH 다. 본인이 이 워크스페이스에서 연 녹음이 열려 있으면 " +
                "409 RECORDING_IN_PROGRESS 다(탈퇴와 같다).",
        )
        .requestSchema(Schema("WorkspaceNameConfirmationRequest"))
        .apply { responseSchema?.let { responseSchema(Schema(it)) } }
}
