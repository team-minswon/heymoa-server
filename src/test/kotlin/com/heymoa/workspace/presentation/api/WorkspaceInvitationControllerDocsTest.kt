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
import com.heymoa.workspace.application.AcceptWorkspaceInvitationByTokenService
import com.heymoa.workspace.application.AcceptWorkspaceInvitationService
import com.heymoa.workspace.application.CancelWorkspaceInvitationService
import com.heymoa.workspace.application.CreateWorkspaceInvitationService
import com.heymoa.workspace.application.DeclineWorkspaceInvitationService
import com.heymoa.workspace.application.GetWorkspaceInvitationsService
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.application.dto.WorkspaceInvitationProjection
import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.DuplicatePendingInvitationException
import com.heymoa.workspace.application.exception.InvitationAccessDeniedException
import com.heymoa.workspace.application.exception.InvitationEmailMismatchException
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(WorkspaceInvitationController::class)
class WorkspaceInvitationControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var createWorkspaceInvitationService: CreateWorkspaceInvitationService

    @MockkBean
    private lateinit var getWorkspaceInvitationsService: GetWorkspaceInvitationsService

    @MockkBean
    private lateinit var cancelWorkspaceInvitationService: CancelWorkspaceInvitationService

    @MockkBean
    private lateinit var acceptWorkspaceInvitationService: AcceptWorkspaceInvitationService

    @MockkBean
    private lateinit var acceptWorkspaceInvitationByTokenService: AcceptWorkspaceInvitationByTokenService

    @MockkBean
    private lateinit var declineWorkspaceInvitationService: DeclineWorkspaceInvitationService

    private val inviteeEmail = "kim@example.com"

    private fun createCommand() = CreateWorkspaceInvitationCommand(
        workspaceId = DocsFixtures.WORKSPACE_ID,
        inviterUserId = DocsFixtures.MEMBER_ID,
        email = inviteeEmail,
        role = WorkspaceMemberRole.MEMBER,
    )

    private fun createRequestBody() = """{"email": "$inviteeEmail", "role": "MEMBER"}"""

    private fun actionResult(status: WorkspaceInvitationStatus) = WorkspaceInvitationResult(
        invitationId = DocsFixtures.INVITATION_ID,
        workspaceId = DocsFixtures.WORKSPACE_ID,
        inviteeUserId = DocsFixtures.MEMBER_ID,
        role = WorkspaceMemberRole.MEMBER,
        status = status,
    )

    private fun actionResponseFields(statusExample: WorkspaceInvitationStatus): Array<FieldDescriptor> =
        AppResponseDocumentation.successResponseFields(
            tsidField("data.invitationId", "초대 식별자", DocsFixtures.INVITATION_ID),
            tsidField("data.workspaceId", "초대가 속한 워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
            fieldWithPath("data.role")
                .description("수락 시 부여될 워크스페이스 역할")
                .docsField(
                    JsonFieldType.STRING,
                    example = "MEMBER",
                    enumValues = WorkspaceMemberRole.entries.map { it.name },
                ),
            fieldWithPath("data.status")
                .description("처리 후 초대 상태")
                .docsField(
                    JsonFieldType.STRING,
                    example = statusExample.name,
                    enumValues = WorkspaceInvitationStatus.entries.map { it.name },
                ),
        ).toTypedArray()

    private fun createRequestFields(): Array<FieldDescriptor> = arrayOf(
        fieldWithPath("email")
            .description("초대할 사용자의 가입 이메일")
            .docsField(JsonFieldType.STRING, example = inviteeEmail, format = "email"),
        fieldWithPath("role")
            .description("수락 시 부여할 워크스페이스 역할")
            .docsField(
                JsonFieldType.STRING,
                example = "MEMBER",
                enumValues = WorkspaceMemberRole.entries.map { it.name },
            ),
    )

    @Test
    @WithMockMember
    fun `초대를 생성한다`() {
        every { createWorkspaceInvitationService(createCommand()) } returns
            actionResult(WorkspaceInvitationStatus.PENDING)

        mockMvc.perform(
            post("/v1/workspaces/{workspaceId}/invitations", DocsFixtures.WORKSPACE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(createRequestBody())
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isCreated)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.invitationId").value(DocsFixtures.INVITATION_ID))
            .andExpect(jsonPath("$.data.status").value("PENDING"))
            .andDo(
                document(
                    identifier = "createWorkspaceInvitation_Success",
                    resourceDetails = createInvitationResource("WorkspaceInvitationActionResponse"),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "초대할 워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                        ),
                        requestFields(*createRequestFields()),
                        responseFields(*actionResponseFields(WorkspaceInvitationStatus.PENDING)),
                    ),
                ),
            )

        verify(exactly = 1) { createWorkspaceInvitationService(createCommand()) }
    }

    @Test
    @WithMockMember
    fun `이메일 형식이 잘못되면 초대 생성을 거부한다`() {
        mockMvc.perform(
            post("/v1/workspaces/{workspaceId}/invitations", DocsFixtures.WORKSPACE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"email": "not-an-email", "role": "MEMBER"}""")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "createWorkspaceInvitation_BadRequest",
                    resourceDetails = createInvitationResource("AppErrorResponse"),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { createWorkspaceInvitationService(any()) }
    }

    @Test
    @WithMockMember
    fun `ADMIN이 아니면 초대 생성을 거부한다`() {
        every { createWorkspaceInvitationService(createCommand()) } throws WorkspaceAccessDeniedException()

        mockMvc.perform(
            post("/v1/workspaces/{workspaceId}/invitations", DocsFixtures.WORKSPACE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(createRequestBody())
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(
                document(
                    identifier = "createWorkspaceInvitation_Forbidden",
                    resourceDetails = createInvitationResource("AppErrorResponse"),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { createWorkspaceInvitationService(createCommand()) }
    }

    @Test
    @WithMockMember
    fun `이미 멤버인 사용자는 초대 생성을 거부한다`() {
        every { createWorkspaceInvitationService(createCommand()) } throws AlreadyWorkspaceMemberException()

        mockMvc.perform(
            post("/v1/workspaces/{workspaceId}/invitations", DocsFixtures.WORKSPACE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(createRequestBody())
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("ALREADY_WORKSPACE_MEMBER"))
            .andDo(
                document(
                    identifier = "createWorkspaceInvitation_AlreadyWorkspaceMemberException",
                    resourceDetails = createInvitationResource("AppErrorResponse"),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { createWorkspaceInvitationService(createCommand()) }
    }

    @Test
    @WithMockMember
    fun `대기 중인 초대가 있으면 초대 생성을 거부한다`() {
        every { createWorkspaceInvitationService(createCommand()) } throws DuplicatePendingInvitationException()

        mockMvc.perform(
            post("/v1/workspaces/{workspaceId}/invitations", DocsFixtures.WORKSPACE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(createRequestBody())
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("DUPLICATE_PENDING_INVITATION"))
            .andDo(
                document(
                    identifier = "createWorkspaceInvitation_DuplicatePendingInvitationException",
                    resourceDetails = createInvitationResource("AppErrorResponse"),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { createWorkspaceInvitationService(createCommand()) }
    }

    @Test
    @WithMockMember
    fun `대기 중인 초대 목록을 조회한다`() {
        every { getWorkspaceInvitationsService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) } returns listOf(
            WorkspaceInvitationProjection(
                invitationId = DocsFixtures.INVITATION_ID,
                inviteeName = "김멤버",
                inviteeEmail = inviteeEmail,
                inviteeImage = "https://cdn.heymoa.com/profiles/member.png",
                role = WorkspaceMemberRole.MEMBER,
                inviterName = DocsFixtures.MEMBER_NAME,
                createdAt = DocsFixtures.OCCURRED_AT,
                expiresAt = DocsFixtures.INVITATION_EXPIRES_AT,
            ),
        )

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/invitations", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.invitations[0].invitationId").value(DocsFixtures.INVITATION_ID))
            .andDo(
                document(
                    identifier = "getWorkspaceInvitations_Success",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Invitations")
                        .summary("대기 중인 초대 목록 조회")
                        .description("워크스페이스의 PENDING 초대를 최신순으로 조회한다. ADMIN만 조회할 수 있다.")
                        .responseSchema(Schema("WorkspaceInvitationListResponse")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "조회할 워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.invitations")
                                    .description("대기 중인 초대 목록. 최신순 정렬")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.invitations[].invitationId", "초대 식별자", DocsFixtures.INVITATION_ID),
                                fieldWithPath("data.invitations[].inviteeName")
                                    .description("초대받은 사용자 이름. 미가입자 초대는 null")
                                    .docsField(JsonFieldType.STRING, nullable = true, example = "김멤버"),
                                fieldWithPath("data.invitations[].inviteeEmail")
                                    .description("초대받은 사용자 이메일")
                                    .docsField(JsonFieldType.STRING, example = inviteeEmail, format = "email"),
                                fieldWithPath("data.invitations[].inviteeImage")
                                    .description("초대받은 사용자 프로필 이미지 URL. 등록되지 않은 경우 null")
                                    .docsField(
                                        type = JsonFieldType.STRING,
                                        nullable = true,
                                        example = "https://cdn.heymoa.com/profiles/member.png",
                                        format = "uri",
                                    ),
                                fieldWithPath("data.invitations[].role")
                                    .description("수락 시 부여될 워크스페이스 역할")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "MEMBER",
                                        enumValues = WorkspaceMemberRole.entries.map { it.name },
                                    ),
                                fieldWithPath("data.invitations[].inviterName")
                                    .description("초대를 보낸 사용자 이름")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_NAME),
                                instantField("data.invitations[].createdAt", "초대 생성 시각"),
                                instantField("data.invitations[].expiresAt", "초대 만료 시각. 지난 뒤에는 수락할 수 없다"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getWorkspaceInvitationsService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `초대를 취소한다`() {
        every {
            cancelWorkspaceInvitationService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
                DocsFixtures.MEMBER_ID,
            )
        } returns actionResult(WorkspaceInvitationStatus.CANCELED)

        mockMvc.perform(
            delete(
                "/v1/workspaces/{workspaceId}/invitations/{invitationId}",
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
            ).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.status").value("CANCELED"))
            .andDo(
                document(
                    identifier = "cancelWorkspaceInvitation_Success",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Invitations")
                        .summary("초대 취소")
                        .description("대기 중인 초대를 취소한다. 해당 워크스페이스의 ADMIN 누구나 취소할 수 있다.")
                        .responseSchema(Schema("WorkspaceInvitationActionResponse")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "초대가 속한 워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                            tsidParameter("invitationId", "취소할 초대 식별자", DocsFixtures.INVITATION_ID),
                        ),
                        responseFields(*actionResponseFields(WorkspaceInvitationStatus.CANCELED)),
                    ),
                ),
            )

        verify(exactly = 1) {
            cancelWorkspaceInvitationService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
                DocsFixtures.MEMBER_ID,
            )
        }
    }

    @Test
    @WithMockMember
    fun `존재하지 않는 초대는 취소할 수 없다`() {
        every {
            cancelWorkspaceInvitationService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
                DocsFixtures.MEMBER_ID,
            )
        } throws InvitationNotFoundException()

        mockMvc.perform(
            delete(
                "/v1/workspaces/{workspaceId}/invitations/{invitationId}",
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
            ).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("INVITATION_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "cancelWorkspaceInvitation_InvitationNotFoundException",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Invitations")
                        .summary("초대 취소")
                        .description("대기 중인 초대를 취소한다. 해당 워크스페이스의 ADMIN 누구나 취소할 수 있다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) {
            cancelWorkspaceInvitationService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
                DocsFixtures.MEMBER_ID,
            )
        }
    }

    @Test
    @WithMockMember
    fun `이미 처리된 초대는 취소할 수 없다`() {
        every {
            cancelWorkspaceInvitationService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
                DocsFixtures.MEMBER_ID,
            )
        } throws InvitationNotPendingException()

        mockMvc.perform(
            delete(
                "/v1/workspaces/{workspaceId}/invitations/{invitationId}",
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
            ).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("INVITATION_NOT_PENDING"))
            .andDo(
                document(
                    identifier = "cancelWorkspaceInvitation_InvitationNotPendingException",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Invitations")
                        .summary("초대 취소")
                        .description("대기 중인 초대를 취소한다. 해당 워크스페이스의 ADMIN 누구나 취소할 수 있다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) {
            cancelWorkspaceInvitationService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
                DocsFixtures.MEMBER_ID,
            )
        }
    }

    @Test
    @WithMockMember
    fun `초대를 수락한다`() {
        every {
            acceptWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID)
        } returns actionResult(WorkspaceInvitationStatus.ACCEPTED)

        mockMvc.perform(
            post("/v1/invitations/{invitationId}/accept", DocsFixtures.INVITATION_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.status").value("ACCEPTED"))
            .andDo(
                document(
                    identifier = "acceptWorkspaceInvitation_Success",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Invitations")
                        .summary("초대 수락")
                        .description("받은 초대를 수락하고 워크스페이스 멤버가 된다. 초대받은 본인만 수락할 수 있으며 기본 워크스페이스는 바뀌지 않는다.")
                        .responseSchema(Schema("WorkspaceInvitationActionResponse")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("invitationId", "수락할 초대 식별자", DocsFixtures.INVITATION_ID),
                        ),
                        responseFields(*actionResponseFields(WorkspaceInvitationStatus.ACCEPTED)),
                    ),
                ),
            )

        verify(exactly = 1) { acceptWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `초대받은 본인이 아니면 수락할 수 없다`() {
        every {
            acceptWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID)
        } throws InvitationAccessDeniedException()

        mockMvc.perform(
            post("/v1/invitations/{invitationId}/accept", DocsFixtures.INVITATION_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("INVITATION_ACCESS_DENIED"))
            .andDo(
                document(
                    identifier = "acceptWorkspaceInvitation_InvitationAccessDeniedException",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Invitations")
                        .summary("초대 수락")
                        .description("받은 초대를 수락하고 워크스페이스 멤버가 된다. 초대받은 본인만 수락할 수 있으며 기본 워크스페이스는 바뀌지 않는다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { acceptWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `이미 처리된 초대는 수락할 수 없다`() {
        every {
            acceptWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID)
        } throws InvitationNotPendingException()

        mockMvc.perform(
            post("/v1/invitations/{invitationId}/accept", DocsFixtures.INVITATION_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("INVITATION_NOT_PENDING"))
            .andDo(
                document(
                    identifier = "acceptWorkspaceInvitation_InvitationNotPendingException",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Invitations")
                        .summary("초대 수락")
                        .description("받은 초대를 수락하고 워크스페이스 멤버가 된다. 초대받은 본인만 수락할 수 있으며 기본 워크스페이스는 바뀌지 않는다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { acceptWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `초대를 거절한다`() {
        every {
            declineWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID)
        } returns actionResult(WorkspaceInvitationStatus.DECLINED)

        mockMvc.perform(
            post("/v1/invitations/{invitationId}/decline", DocsFixtures.INVITATION_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.status").value("DECLINED"))
            .andDo(
                document(
                    identifier = "declineWorkspaceInvitation_Success",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Invitations")
                        .summary("초대 거절")
                        .description("받은 초대를 거절한다. 초대받은 본인만 거절할 수 있다.")
                        .responseSchema(Schema("WorkspaceInvitationActionResponse")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("invitationId", "거절할 초대 식별자", DocsFixtures.INVITATION_ID),
                        ),
                        responseFields(*actionResponseFields(WorkspaceInvitationStatus.DECLINED)),
                    ),
                ),
            )

        verify(exactly = 1) { declineWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID) }
    }

    // 초대 생성 operation의 모든 문서 리소스는 같은 request schema 이름을 선언해야 한다. 하나라도
    // 빠지면 restdocs-api-spec이 경로 + 해시로 이름을 지어내(v1-workspaces-...-1055786918) 계약에 남는다.
    private fun createInvitationResource(responseSchema: String) = resourceDetails()
        .tag("Workspace Invitations")
        .summary("워크스페이스 초대 생성")
        .description("이메일로 워크스페이스에 초대한다. ADMIN만 초대할 수 있다. 가입자에게는 인앱 알림과 초대 이메일이, 미가입자에게는 초대 이메일이 발송되며 링크로 가입 후 합류한다.")
        .requestSchema(Schema("CreateWorkspaceInvitationRequest"))
        .responseSchema(Schema(responseSchema))

    private fun errorDocument(identifier: String, summary: String, description: String) = document(
        identifier = identifier,
        resourceDetails = resourceDetails()
            .tag("Workspace Invitations")
            .summary(summary)
            .description(description)
            .responseSchema(Schema("AppErrorResponse")),
        snippets = arrayOf(
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    @Test
    @WithMockMember
    fun `멤버가 아니면 초대 생성 시 워크스페이스를 찾을 수 없다`() {
        every { createWorkspaceInvitationService(createCommand()) } throws WorkspaceNotFoundException()

        mockMvc.perform(
            post("/v1/workspaces/{workspaceId}/invitations", DocsFixtures.WORKSPACE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(createRequestBody())
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "createWorkspaceInvitation_WorkspaceNotFoundException",
                    resourceDetails = createInvitationResource("AppErrorResponse"),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { createWorkspaceInvitationService(createCommand()) }
    }

    @Test
    @WithMockMember
    fun `멤버가 아니면 초대 목록 조회 시 워크스페이스를 찾을 수 없다`() {
        every {
            getWorkspaceInvitationsService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID)
        } throws WorkspaceNotFoundException()

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/invitations", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(
                errorDocument(
                    "getWorkspaceInvitations_WorkspaceNotFoundException",
                    "대기 중인 초대 목록 조회",
                    "워크스페이스의 PENDING 초대를 최신순으로 조회한다. ADMIN만 조회할 수 있다.",
                ),
            )

        verify(exactly = 1) { getWorkspaceInvitationsService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `ADMIN이 아니면 초대 목록을 조회할 수 없다`() {
        every {
            getWorkspaceInvitationsService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID)
        } throws WorkspaceAccessDeniedException()

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/invitations", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(
                errorDocument(
                    "getWorkspaceInvitations_Forbidden",
                    "대기 중인 초대 목록 조회",
                    "워크스페이스의 PENDING 초대를 최신순으로 조회한다. ADMIN만 조회할 수 있다.",
                ),
            )

        verify(exactly = 1) { getWorkspaceInvitationsService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `멤버가 아니면 초대 취소 시 워크스페이스를 찾을 수 없다`() {
        every {
            cancelWorkspaceInvitationService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
                DocsFixtures.MEMBER_ID,
            )
        } throws WorkspaceNotFoundException()

        mockMvc.perform(
            delete(
                "/v1/workspaces/{workspaceId}/invitations/{invitationId}",
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
            ).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(
                errorDocument(
                    "cancelWorkspaceInvitation_WorkspaceNotFoundException",
                    "초대 취소",
                    "대기 중인 초대를 취소한다. 해당 워크스페이스의 ADMIN 누구나 취소할 수 있다.",
                ),
            )

        verify(exactly = 1) {
            cancelWorkspaceInvitationService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
                DocsFixtures.MEMBER_ID,
            )
        }
    }

    @Test
    @WithMockMember
    fun `ADMIN이 아니면 초대를 취소할 수 없다`() {
        every {
            cancelWorkspaceInvitationService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
                DocsFixtures.MEMBER_ID,
            )
        } throws WorkspaceAccessDeniedException()

        mockMvc.perform(
            delete(
                "/v1/workspaces/{workspaceId}/invitations/{invitationId}",
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
            ).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(
                errorDocument(
                    "cancelWorkspaceInvitation_Forbidden",
                    "초대 취소",
                    "대기 중인 초대를 취소한다. 해당 워크스페이스의 ADMIN 누구나 취소할 수 있다.",
                ),
            )

        verify(exactly = 1) {
            cancelWorkspaceInvitationService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.INVITATION_ID,
                DocsFixtures.MEMBER_ID,
            )
        }
    }

    @Test
    @WithMockMember
    fun `존재하지 않는 초대는 수락할 수 없다`() {
        every {
            acceptWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID)
        } throws InvitationNotFoundException()

        mockMvc.perform(
            post("/v1/invitations/{invitationId}/accept", DocsFixtures.INVITATION_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("INVITATION_NOT_FOUND"))
            .andDo(
                errorDocument(
                    "acceptWorkspaceInvitation_InvitationNotFoundException",
                    "초대 수락",
                    "받은 초대를 수락하고 워크스페이스 멤버가 된다. 초대받은 본인만 수락할 수 있으며 기본 워크스페이스는 바뀌지 않는다.",
                ),
            )

        verify(exactly = 1) { acceptWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `존재하지 않는 초대는 거절할 수 없다`() {
        every {
            declineWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID)
        } throws InvitationNotFoundException()

        mockMvc.perform(
            post("/v1/invitations/{invitationId}/decline", DocsFixtures.INVITATION_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("INVITATION_NOT_FOUND"))
            .andDo(
                errorDocument(
                    "declineWorkspaceInvitation_InvitationNotFoundException",
                    "초대 거절",
                    "받은 초대를 거절한다. 초대받은 본인만 거절할 수 있다.",
                ),
            )

        verify(exactly = 1) { declineWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `초대받은 본인이 아니면 거절할 수 없다`() {
        every {
            declineWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID)
        } throws InvitationAccessDeniedException()

        mockMvc.perform(
            post("/v1/invitations/{invitationId}/decline", DocsFixtures.INVITATION_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("INVITATION_ACCESS_DENIED"))
            .andDo(
                errorDocument(
                    "declineWorkspaceInvitation_InvitationAccessDeniedException",
                    "초대 거절",
                    "받은 초대를 거절한다. 초대받은 본인만 거절할 수 있다.",
                ),
            )

        verify(exactly = 1) { declineWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `이미 처리된 초대는 거절할 수 없다`() {
        every {
            declineWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID)
        } throws InvitationNotPendingException()

        mockMvc.perform(
            post("/v1/invitations/{invitationId}/decline", DocsFixtures.INVITATION_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("INVITATION_NOT_PENDING"))
            .andDo(
                errorDocument(
                    "declineWorkspaceInvitation_InvitationNotPendingException",
                    "초대 거절",
                    "받은 초대를 거절한다. 초대받은 본인만 거절할 수 있다.",
                ),
            )

        verify(exactly = 1) { declineWorkspaceInvitationService(DocsFixtures.INVITATION_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `초대 ID 형식이 잘못되면 수락 요청을 거부한다`() {
        mockMvc.perform(
            post("/v1/invitations/{invitationId}/accept", "short-id")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                errorDocument(
                    "acceptWorkspaceInvitation_BadRequest",
                    "초대 수락",
                    "받은 초대를 수락하고 워크스페이스 멤버가 된다. 초대받은 본인만 수락할 수 있으며 기본 워크스페이스는 바뀌지 않는다.",
                ),
            )

        verify(exactly = 0) { acceptWorkspaceInvitationService(any(), any()) }
    }

    @Test
    @WithMockMember
    fun `초대 ID 형식이 잘못되면 거절 요청을 거부한다`() {
        mockMvc.perform(
            post("/v1/invitations/{invitationId}/decline", "short-id")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                errorDocument(
                    "declineWorkspaceInvitation_BadRequest",
                    "초대 거절",
                    "받은 초대를 거절한다. 초대받은 본인만 거절할 수 있다.",
                ),
            )

        verify(exactly = 0) { declineWorkspaceInvitationService(any(), any()) }
    }

    @Test
    @WithMockMember
    fun `초대 ID 형식이 잘못되면 취소 요청을 거부한다`() {
        mockMvc.perform(
            delete(
                "/v1/workspaces/{workspaceId}/invitations/{invitationId}",
                DocsFixtures.WORKSPACE_ID,
                "short-id",
            ).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                errorDocument(
                    "cancelWorkspaceInvitation_BadRequest",
                    "초대 취소",
                    "대기 중인 초대를 취소한다. 해당 워크스페이스의 ADMIN 누구나 취소할 수 있다.",
                ),
            )

        verify(exactly = 0) { cancelWorkspaceInvitationService(any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `워크스페이스 ID 형식이 잘못되면 초대 목록 요청을 거부한다`() {
        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/invitations", "short-id")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                errorDocument(
                    "getWorkspaceInvitations_BadRequest",
                    "대기 중인 초대 목록 조회",
                    "워크스페이스의 PENDING 초대를 최신순으로 조회한다. ADMIN만 조회할 수 있다.",
                ),
            )

        verify(exactly = 0) { getWorkspaceInvitationsService(any(), any()) }
    }

    // accept-by-token operation의 모든 문서 리소스가 같은 request schema 이름을 선언해야 한다
    // (createInvitationResource와 같은 이유 — 빠지면 경로+해시 이름이 계약에 남는다)
    private fun acceptByTokenResource(responseSchema: String) = resourceDetails()
        .tag("Workspace Invitations")
        .summary("토큰으로 초대 수락")
        .description(
            "초대 이메일 링크의 토큰으로 초대를 수락하고 워크스페이스 멤버가 된다. " +
                "로그인 계정 이메일이 초대받은 이메일과 같아야 하며, 링크는 생성 1일 후 만료된다.",
        )
        .requestSchema(Schema("AcceptInvitationByTokenRequest"))
        .responseSchema(Schema(responseSchema))

    private fun acceptByTokenRequestBody() = """{"token": "${DocsFixtures.INVITATION_TOKEN}"}"""

    @Test
    @WithMockMember
    fun `토큰으로 초대를 수락한다`() {
        every {
            acceptWorkspaceInvitationByTokenService(DocsFixtures.INVITATION_TOKEN, DocsFixtures.MEMBER_ID)
        } returns actionResult(WorkspaceInvitationStatus.ACCEPTED)

        mockMvc.perform(
            post("/v1/invitations/accept-by-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(acceptByTokenRequestBody())
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.status").value("ACCEPTED"))
            .andExpect(jsonPath("$.data.workspaceId").value(DocsFixtures.WORKSPACE_ID))
            .andDo(
                document(
                    identifier = "acceptInvitationByToken_Success",
                    resourceDetails = acceptByTokenResource("WorkspaceInvitationActionResponse"),
                    snippets = arrayOf(
                        requestFields(
                            fieldWithPath("token")
                                .description("초대 이메일 링크에 실린 수락 토큰")
                                .docsField(
                                    JsonFieldType.STRING,
                                    example = DocsFixtures.INVITATION_TOKEN,
                                    maxLength = 64,
                                ),
                        ),
                        responseFields(*actionResponseFields(WorkspaceInvitationStatus.ACCEPTED)),
                    ),
                ),
            )

        verify(exactly = 1) {
            acceptWorkspaceInvitationByTokenService(DocsFixtures.INVITATION_TOKEN, DocsFixtures.MEMBER_ID)
        }
    }

    @Test
    @WithMockMember
    fun `토큰이 비어 있으면 수락 요청을 거부한다`() {
        mockMvc.perform(
            post("/v1/invitations/accept-by-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token": ""}""")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "acceptInvitationByToken_BadRequest",
                    resourceDetails = acceptByTokenResource("AppErrorResponse"),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { acceptWorkspaceInvitationByTokenService(any(), any()) }
    }

    @Test
    @WithMockMember
    fun `유효하지 않은 토큰이면 초대를 찾을 수 없다`() {
        every {
            acceptWorkspaceInvitationByTokenService(DocsFixtures.INVITATION_TOKEN, DocsFixtures.MEMBER_ID)
        } throws InvitationNotFoundException()

        mockMvc.perform(
            post("/v1/invitations/accept-by-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(acceptByTokenRequestBody())
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("INVITATION_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "acceptInvitationByToken_InvitationNotFoundException",
                    resourceDetails = acceptByTokenResource("AppErrorResponse"),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) {
            acceptWorkspaceInvitationByTokenService(DocsFixtures.INVITATION_TOKEN, DocsFixtures.MEMBER_ID)
        }
    }

    @Test
    @WithMockMember
    fun `만료된 초대는 토큰으로 수락할 수 없다`() {
        every {
            acceptWorkspaceInvitationByTokenService(DocsFixtures.INVITATION_TOKEN, DocsFixtures.MEMBER_ID)
        } throws InvitationExpiredException()

        mockMvc.perform(
            post("/v1/invitations/accept-by-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(acceptByTokenRequestBody())
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("INVITATION_EXPIRED"))
            .andDo(
                document(
                    identifier = "acceptInvitationByToken_InvitationExpiredException",
                    resourceDetails = acceptByTokenResource("AppErrorResponse"),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) {
            acceptWorkspaceInvitationByTokenService(DocsFixtures.INVITATION_TOKEN, DocsFixtures.MEMBER_ID)
        }
    }

    @Test
    @WithMockMember
    fun `이미 처리된 초대는 토큰으로 수락할 수 없다`() {
        every {
            acceptWorkspaceInvitationByTokenService(DocsFixtures.INVITATION_TOKEN, DocsFixtures.MEMBER_ID)
        } throws InvitationNotPendingException()

        mockMvc.perform(
            post("/v1/invitations/accept-by-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(acceptByTokenRequestBody())
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("INVITATION_NOT_PENDING"))
            .andDo(
                document(
                    identifier = "acceptInvitationByToken_InvitationNotPendingException",
                    resourceDetails = acceptByTokenResource("AppErrorResponse"),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) {
            acceptWorkspaceInvitationByTokenService(DocsFixtures.INVITATION_TOKEN, DocsFixtures.MEMBER_ID)
        }
    }

    @Test
    @WithMockMember
    fun `이미 멤버면 토큰으로 수락할 수 없다`() {
        every {
            acceptWorkspaceInvitationByTokenService(DocsFixtures.INVITATION_TOKEN, DocsFixtures.MEMBER_ID)
        } throws AlreadyWorkspaceMemberException()

        mockMvc.perform(
            post("/v1/invitations/accept-by-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(acceptByTokenRequestBody())
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("ALREADY_WORKSPACE_MEMBER"))
            .andDo(
                document(
                    identifier = "acceptInvitationByToken_AlreadyWorkspaceMemberException",
                    resourceDetails = acceptByTokenResource("AppErrorResponse"),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) {
            acceptWorkspaceInvitationByTokenService(DocsFixtures.INVITATION_TOKEN, DocsFixtures.MEMBER_ID)
        }
    }

    @Test
    @WithMockMember
    fun `초대 이메일과 다른 계정은 토큰으로 수락할 수 없다`() {
        every {
            acceptWorkspaceInvitationByTokenService(DocsFixtures.INVITATION_TOKEN, DocsFixtures.MEMBER_ID)
        } throws InvitationEmailMismatchException()

        mockMvc.perform(
            post("/v1/invitations/accept-by-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(acceptByTokenRequestBody())
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("INVITATION_EMAIL_MISMATCH"))
            .andDo(
                document(
                    identifier = "acceptInvitationByToken_InvitationEmailMismatchException",
                    resourceDetails = acceptByTokenResource("AppErrorResponse"),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) {
            acceptWorkspaceInvitationByTokenService(DocsFixtures.INVITATION_TOKEN, DocsFixtures.MEMBER_ID)
        }
    }
}
