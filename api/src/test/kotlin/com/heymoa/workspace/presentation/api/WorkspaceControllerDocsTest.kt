package com.heymoa.workspace.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.shared.application.exception.ReauthRequiredException
import com.heymoa.shared.application.exception.RecordingInProgressException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.workspace.application.CreateWorkspaceService
import com.heymoa.workspace.application.DeleteWorkspaceService
import com.heymoa.workspace.application.GetWorkspaceService
import com.heymoa.workspace.application.GetWorkspacesService
import com.heymoa.workspace.application.UpdateWorkspaceService
import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.application.dto.CreateWorkspaceResult
import com.heymoa.workspace.application.dto.UpdateWorkspaceCommand
import com.heymoa.workspace.application.dto.UpdateWorkspaceResult
import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNameMismatchException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.mockk.every
import io.mockk.verify
import jakarta.servlet.http.Cookie
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class WorkspaceControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var createWorkspaceService: CreateWorkspaceService

    @Autowired
    private lateinit var getWorkspacesService: GetWorkspacesService

    @Autowired
    private lateinit var getWorkspaceService: GetWorkspaceService

    @Autowired
    private lateinit var updateWorkspaceService: UpdateWorkspaceService

    @Autowired
    private lateinit var deleteWorkspaceService: DeleteWorkspaceService

    @Test
    @WithMockMember
    fun `워크스페이스를 생성한다`() {
        every {
            createWorkspaceService(
                CreateWorkspaceCommand(
                    DocsFixtures.MEMBER_ID,
                    DocsFixtures.WORKSPACE_NAME,
                    DocsFixtures.WORKSPACE_DESCRIPTION,
                ),
            )
        } returns createWorkspaceResult()

        mockMvc.perform(
            post("/v1/workspaces")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "name" to DocsFixtures.WORKSPACE_NAME,
                            "description" to DocsFixtures.WORKSPACE_DESCRIPTION,
                        ),
                    ),
                ),
        )
            .andExpect(status().isCreated)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.workspaceId").value(DocsFixtures.WORKSPACE_ID))
            .andExpect(jsonPath("$.data.role").value("ADMIN"))
            .andDo(
                document(
                    identifier = "createWorkspace_Success",
                    resourceDetails = workspaceResource(
                        summary = "워크스페이스 생성",
                        description = "현재 사용자가 관리할 새 워크스페이스를 생성한다.",
                        requestSchema = "CreateWorkspaceRequest",
                        responseSchema = "CreateWorkspaceResponse",
                    ),
                    snippets = arrayOf(
                        requestFields(*workspaceRequestFields().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *workspaceResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            createWorkspaceService(
                CreateWorkspaceCommand(
                    DocsFixtures.MEMBER_ID,
                    DocsFixtures.WORKSPACE_NAME,
                    DocsFixtures.WORKSPACE_DESCRIPTION,
                ),
            )
        }
    }

    @Test
    @WithMockMember
    fun `워크스페이스 생성 요청이 유효하지 않으면 잘못된 요청을 응답한다`() {
        mockMvc.perform(
            post("/v1/workspaces")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content("""{"name":"","description":null}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                documentError(
                    identifier = "createWorkspace_BadRequest",
                    summary = "워크스페이스 생성",
                    description = "현재 사용자가 관리할 새 워크스페이스를 생성한다.",
                    requestSchema = "CreateWorkspaceRequest",
                    requestFields = workspaceRequestFields(),
                ),
            )

        verify(exactly = 0) { createWorkspaceService(any()) }
    }

    @Test
    @WithMockMember
    fun `참여 중인 워크스페이스 목록을 조회한다`() {
        every { getWorkspacesService(DocsFixtures.MEMBER_ID) } returns listOf(workspaceProjection())

        mockMvc.perform(get("/v1/workspaces").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.workspaces[0].workspaceId").value(DocsFixtures.WORKSPACE_ID))
            .andDo(
                document(
                    identifier = "getWorkspaces_Success",
                    resourceDetails = workspaceResource(
                        summary = "워크스페이스 목록 조회",
                        description = "현재 사용자가 참여 중인 워크스페이스 목록을 합류한 순서로 조회한다.",
                        responseSchema = "WorkspaceListResponse",
                    ),
                    snippets = arrayOf(
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.workspaces")
                                    .description("워크스페이스 목록")
                                    .docsField(JsonFieldType.ARRAY),
                                *workspaceResponseFields("data.workspaces[]").toTypedArray(),
                                agentAccessAllowedField("data.workspaces[]"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getWorkspacesService(DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `워크스페이스를 조회한다`() {
        every {
            getWorkspaceService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID)
        } returns workspaceProjection()

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.workspaceId").value(DocsFixtures.WORKSPACE_ID))
            .andDo(
                document(
                    identifier = "getWorkspace_Success",
                    resourceDetails = workspaceResource(
                        summary = "워크스페이스 조회",
                        description = "현재 사용자가 참여 중인 워크스페이스를 조회한다.",
                        responseSchema = "WorkspaceResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *workspaceResponseFields("data").toTypedArray(),
                                agentAccessAllowedField("data"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `워크스페이스를 찾을 수 없으면 핵심 예외를 응답한다`() {
        every {
            getWorkspaceService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID)
        } throws WorkspaceNotFoundException()

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(
                documentError(
                    identifier = "getWorkspace_WorkspaceNotFoundException",
                    summary = "워크스페이스 조회",
                    description = "현재 사용자가 참여 중인 워크스페이스를 조회한다.",
                    pathParameters = listOf(workspaceIdParameter()),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `워크스페이스를 수정한다`() {
        every {
            updateWorkspaceService(
                UpdateWorkspaceCommand(
                    DocsFixtures.MEMBER_ID,
                    DocsFixtures.WORKSPACE_ID,
                    DocsFixtures.WORKSPACE_NAME,
                    DocsFixtures.WORKSPACE_DESCRIPTION,
                ),
            )
        } returns UpdateWorkspaceResult(
            DocsFixtures.WORKSPACE_ID,
            DocsFixtures.WORKSPACE_NAME,
            DocsFixtures.WORKSPACE_DESCRIPTION,
        )

        mockMvc.perform(
            put("/v1/workspaces/{workspaceId}", DocsFixtures.WORKSPACE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "name" to DocsFixtures.WORKSPACE_NAME,
                            "description" to DocsFixtures.WORKSPACE_DESCRIPTION,
                        ),
                    ),
                ),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.workspaceId").value(DocsFixtures.WORKSPACE_ID))
            .andDo(
                document(
                    identifier = "updateWorkspace_Success",
                    resourceDetails = workspaceResource(
                        summary = "워크스페이스 수정",
                        description = "관리자 권한으로 워크스페이스 이름과 설명을 수정한다.",
                        requestSchema = "UpdateWorkspaceRequest",
                        responseSchema = "UpdateWorkspaceResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        requestFields(*workspaceRequestFields().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                workspaceIdResponseField("data.workspaceId"),
                                fieldWithPath("data.name")
                                    .description("워크스페이스 이름")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.WORKSPACE_NAME),
                                fieldWithPath("data.description")
                                    .description("워크스페이스 설명")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        example = DocsFixtures.WORKSPACE_DESCRIPTION,
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `워크스페이스 수정 요청이 유효하지 않으면 잘못된 요청을 응답한다`() {
        mockMvc.perform(
            put("/v1/workspaces/{workspaceId}", DocsFixtures.WORKSPACE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content("""{"name":"","description":null}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                documentError(
                    identifier = "updateWorkspace_BadRequest",
                    summary = "워크스페이스 수정",
                    description = "관리자 권한으로 워크스페이스 이름과 설명을 수정한다.",
                    requestSchema = "UpdateWorkspaceRequest",
                    pathParameters = listOf(workspaceIdParameter()),
                    requestFields = workspaceRequestFields(),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `수정할 워크스페이스를 찾을 수 없으면 핵심 예외를 응답한다`() {
        every { updateWorkspaceService(any()) } throws WorkspaceNotFoundException()

        documentUpdateWorkspaceError(
            identifier = "updateWorkspace_WorkspaceNotFoundException",
            status = 404,
            expectedCode = "WORKSPACE_NOT_FOUND",
        )
    }

    @Test
    @WithMockMember
    fun `워크스페이스 수정 권한이 없으면 핵심 예외를 응답한다`() {
        every { updateWorkspaceService(any()) } throws WorkspaceAccessDeniedException()

        documentUpdateWorkspaceError(
            identifier = "updateWorkspace_WorkspaceAccessDeniedException",
            status = 403,
            expectedCode = "WORKSPACE_ACCESS_DENIED",
        )
    }

    @Test
    @WithMockMember
    fun `관리자가 이름과 재로그인 증명으로 워크스페이스를 지운다`() {
        every {
            deleteWorkspaceService(
                DocsFixtures.MEMBER_ID,
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.WORKSPACE_NAME,
                PROOF,
            )
        } returns Unit

        mockMvc.perform(deleteWorkspaceRequest(DocsFixtures.WORKSPACE_NAME))
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "deleteWorkspace_Success",
                    resourceDetails = deleteWorkspaceResource(),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        requestFields(deleteWorkspaceFields()),
                    ),
                ),
            )

        verify(exactly = 1) {
            deleteWorkspaceService(
                DocsFixtures.MEMBER_ID,
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.WORKSPACE_NAME,
                PROOF,
            )
        }
    }

    @Test
    @WithMockMember
    fun `이름이 없으면 400 이고 지우지 않는다`() {
        mockMvc.perform(deleteWorkspaceRequest(null))
            .andExpect(status().isBadRequest)
            .andDo(deleteWorkspaceError("deleteWorkspace_BadRequest", documentBody = false))

        verify(exactly = 0) { deleteWorkspaceService(any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `워크스페이스 삭제의 핵심 예외`() {
        listOf(
            Triple(WorkspaceNameMismatchException(), 400, "WORKSPACE_NAME_MISMATCH"),
            Triple(ReauthRequiredException(), 403, "REAUTH_REQUIRED"),
            Triple(WorkspaceAccessDeniedException(), 403, "WORKSPACE_ACCESS_DENIED"),
            Triple(WorkspaceNotFoundException(), 404, "WORKSPACE_NOT_FOUND"),
            Triple(RecordingInProgressException(), 409, "RECORDING_IN_PROGRESS"),
        ).forEach { (exception, code, errorCode) ->
            every { deleteWorkspaceService(any(), any(), any(), any()) } throws exception

            mockMvc.perform(deleteWorkspaceRequest(DocsFixtures.WORKSPACE_NAME))
                .andExpect(status().`is`(code))
                .andExpect(jsonPath("$.error.code").value(errorCode))
                .andDo(deleteWorkspaceError("deleteWorkspace_${exception.javaClass.simpleName}"))
        }
    }

    private fun deleteWorkspaceRequest(name: String?) =
        delete("/v1/workspaces/{workspaceId}", DocsFixtures.WORKSPACE_ID)
            .cookie(Cookie("reauth_proof", PROOF))
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(mapOf("workspaceName" to name)))

    private fun deleteWorkspaceError(identifier: String, documentBody: Boolean = true) = document(
        identifier = identifier,
        resourceDetails = deleteWorkspaceResource().responseSchema(Schema("AppErrorResponse")),
        snippets = listOfNotNull(
            pathParameters(workspaceIdParameter()),
            requestFields(deleteWorkspaceFields()).takeIf { documentBody },
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ).toTypedArray(),
    )

    private fun deleteWorkspaceResource() = resourceDetails()
        .tag("Workspaces")
        .summary("워크스페이스 삭제")
        .description(
            "ADMIN 만. 본문의 이름이 지금 이름과(앞뒤 공백만 걷고) 같고, HttpOnly 쿠키 reauth_proof 에 " +
                "WORKSPACE_DELETION 재로그인 증명(`/v1/auth/oauth2/authorize/google?reauth=WORKSPACE_DELETION`, 5분·1회)이 " +
                "있어야 한다. 성공하면 모든 멤버의 접근이 즉시 막히고(이후 404) 실제 삭제는 비동기로 끝나며 멤버 전원에게 메일이 " +
                "간다. 녹음 중인 회의가 있으면 409. 성공 응답은 증명 쿠키를 지운다.",
        )
        .requestSchema(Schema("WorkspaceNameConfirmationRequest"))

    private fun deleteWorkspaceFields() = fieldWithPath("workspaceName")
        .description("확인으로 입력한 워크스페이스 이름. 지금 이름과 앞뒤 공백만 걷고 정확히 같아야 한다")
        .docsField(JsonFieldType.STRING, maxLength = 200)

    private fun documentUpdateWorkspaceError(identifier: String, status: Int, expectedCode: String) {
        mockMvc.perform(
            put("/v1/workspaces/{workspaceId}", DocsFixtures.WORKSPACE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "name" to DocsFixtures.WORKSPACE_NAME,
                            "description" to DocsFixtures.WORKSPACE_DESCRIPTION,
                        ),
                    ),
                ),
        )
            .andExpect(status().`is`(status))
            .andExpect(jsonPath("$.error.code").value(expectedCode))
            .andDo(
                documentError(
                    identifier = identifier,
                    summary = "워크스페이스 수정",
                    description = "관리자 권한으로 워크스페이스 이름과 설명을 수정한다.",
                    requestSchema = "UpdateWorkspaceRequest",
                    pathParameters = listOf(workspaceIdParameter()),
                    requestFields = workspaceRequestFields(),
                ),
            )
    }

    private fun documentError(
        identifier: String,
        summary: String,
        description: String,
        requestSchema: String? = null,
        pathParameters: List<org.springframework.restdocs.request.ParameterDescriptor> = emptyList(),
        requestFields: List<FieldDescriptor> = emptyList(),
    ) = document(
        identifier = identifier,
        resourceDetails = workspaceResource(
            summary = summary,
            description = description,
            requestSchema = requestSchema,
            responseSchema = "AppErrorResponse",
        ),
        snippets = buildList {
            if (pathParameters.isNotEmpty()) add(pathParameters(*pathParameters.toTypedArray()))
            if (requestFields.isNotEmpty()) add(requestFields(*requestFields.toTypedArray()))
            add(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()))
        }.toTypedArray(),
    )

    private fun workspaceResource(
        summary: String,
        description: String,
        requestSchema: String? = null,
        responseSchema: String? = null,
    ) = resourceDetails()
        .tag("Workspaces")
        .summary(summary)
        .description(description)
        .apply {
            requestSchema?.let { requestSchema(Schema(it)) }
            responseSchema?.let { responseSchema(Schema(it)) }
        }

    private fun workspaceRequestFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("name")
            .description("워크스페이스 이름")
            .docsField(
                JsonFieldType.STRING,
                example = DocsFixtures.WORKSPACE_NAME,
                minLength = 1,
                maxLength = 100,
            ),
        fieldWithPath("description")
            .description("워크스페이스 설명")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                example = DocsFixtures.WORKSPACE_DESCRIPTION,
                maxLength = 1_000,
            ),
    )

    private fun workspaceResponseFields(prefix: String): List<FieldDescriptor> = listOf(
        workspaceIdResponseField("$prefix.workspaceId"),
        fieldWithPath("$prefix.name")
            .description("워크스페이스 이름")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.WORKSPACE_NAME, maxLength = 100),
        fieldWithPath("$prefix.description")
            .description("워크스페이스 설명")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                example = DocsFixtures.WORKSPACE_DESCRIPTION,
                maxLength = 1_000,
            ),
        fieldWithPath("$prefix.role")
            .description("현재 사용자의 워크스페이스 역할")
            .docsField(
                JsonFieldType.STRING,
                example = "ADMIN",
                enumValues = WorkspaceMemberRole.entries.map { it.name },
            ),
    )

    /** 생성 응답에는 없다 — 새 워크스페이스는 늘 켜짐이다. */
    private fun agentAccessAllowedField(prefix: String): FieldDescriptor = fieldWithPath("$prefix.agentAccessAllowed")
        .description(
            "외부 에이전트 연결 허용 여부. false 면 ADMIN 이 꺼서 이 워크스페이스로 개인 토큰 발급·OAuth 허락이 " +
                "403 AGENT_ACCESS_DISABLED 로 거절된다",
        )
        .docsField(JsonFieldType.BOOLEAN, example = true)

    private fun workspaceIdResponseField(path: String): FieldDescriptor = fieldWithPath(path)
        .description("워크스페이스의 13자리 TSID")
        .docsField(
            JsonFieldType.STRING,
            example = DocsFixtures.WORKSPACE_ID,
            pattern = DocsFixtures.TSID_PATTERN,
        )

    private fun workspaceIdParameter() = parameterWithName("workspaceId")
        .description("워크스페이스의 13자리 TSID")
        .docsParameter(
            example = DocsFixtures.WORKSPACE_ID,
            pattern = DocsFixtures.TSID_PATTERN,
        )

    private fun createWorkspaceResult() = CreateWorkspaceResult(
        workspaceId = DocsFixtures.WORKSPACE_ID,
        name = DocsFixtures.WORKSPACE_NAME,
        description = DocsFixtures.WORKSPACE_DESCRIPTION,
        role = WorkspaceMemberRole.ADMIN,
    )

    private fun workspaceProjection() = WorkspaceSummaryProjection(
        workspaceId = DocsFixtures.WORKSPACE_ID,
        name = DocsFixtures.WORKSPACE_NAME,
        description = DocsFixtures.WORKSPACE_DESCRIPTION,
        role = WorkspaceMemberRole.ADMIN,
        agentAccessAllowed = true,
    )

    private companion object {
        const val PROOF = "reauth-proof-example"
    }
}
