package com.heymoa.workspace.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.workspace.application.ChangeDefaultWorkspaceService
import com.heymoa.workspace.application.CreateWorkspaceService
import com.heymoa.workspace.application.GetWorkspaceService
import com.heymoa.workspace.application.GetWorkspacesService
import com.heymoa.workspace.application.UpdateWorkspaceService
import com.heymoa.workspace.application.dto.ChangeDefaultWorkspaceResult
import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.application.dto.CreateWorkspaceResult
import com.heymoa.workspace.application.dto.UpdateWorkspaceCommand
import com.heymoa.workspace.application.dto.UpdateWorkspaceResult
import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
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

@WebMvcTest(WorkspaceController::class)
class WorkspaceControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var createWorkspaceService: CreateWorkspaceService

    @MockkBean
    private lateinit var getWorkspacesService: GetWorkspacesService

    @MockkBean
    private lateinit var getWorkspaceService: GetWorkspaceService

    @MockkBean
    private lateinit var changeDefaultWorkspaceService: ChangeDefaultWorkspaceService

    @MockkBean
    private lateinit var updateWorkspaceService: UpdateWorkspaceService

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
            .andExpect(jsonPath("$.data.role").value("OWNER"))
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
    fun `워크스페이스 생성 사용자를 찾을 수 없으면 핵심 예외를 응답한다`() {
        every { createWorkspaceService(any()) } throws UserNotFoundException()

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
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("USER_NOT_FOUND"))
            .andDo(
                documentError(
                    identifier = "createWorkspace_UserNotFoundException",
                    summary = "워크스페이스 생성",
                    description = "현재 사용자가 OWNER인 새 워크스페이스를 생성한다.",
                    requestSchema = "CreateWorkspaceRequest",
                    requestFields = workspaceRequestFields(),
                ),
            )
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
                        description = "현재 사용자가 참여 중인 워크스페이스 목록을 조회한다.",
                        responseSchema = "WorkspaceListResponse",
                    ),
                    snippets = arrayOf(
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.workspaces")
                                    .description("워크스페이스 목록")
                                    .docsField(JsonFieldType.ARRAY),
                                *workspaceResponseFields("data.workspaces[]").toTypedArray(),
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
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `워크스페이스 식별자가 유효하지 않으면 잘못된 요청을 응답한다`() {
        mockMvc.perform(get("/v1/workspaces/{workspaceId}", "short").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                documentError(
                    identifier = "getWorkspace_BadRequest",
                    summary = "워크스페이스 조회",
                    description = "현재 사용자가 참여 중인 워크스페이스를 조회한다.",
                    pathParameters = listOf(workspaceIdParameter()),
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
    fun `기본 워크스페이스를 변경한다`() {
        every {
            changeDefaultWorkspaceService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID)
        } returns ChangeDefaultWorkspaceResult(DocsFixtures.WORKSPACE_ID)

        mockMvc.perform(
            put("/v1/users/me/default-workspace")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content("""{"workspaceId":"${DocsFixtures.WORKSPACE_ID}"}"""),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.workspaceId").value(DocsFixtures.WORKSPACE_ID))
            .andDo(
                document(
                    identifier = "changeDefaultWorkspace_Success",
                    resourceDetails = workspaceResource(
                        summary = "기본 워크스페이스 변경",
                        description = "현재 사용자의 기본 워크스페이스를 변경한다.",
                        requestSchema = "ChangeDefaultWorkspaceRequest",
                        responseSchema = "ChangeDefaultWorkspaceResponse",
                    ),
                    snippets = arrayOf(
                        requestFields(workspaceIdRequestField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                workspaceIdResponseField("data.workspaceId"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `기본 워크스페이스 변경 요청이 유효하지 않으면 잘못된 요청을 응답한다`() {
        mockMvc.perform(
            put("/v1/users/me/default-workspace")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content("""{"workspaceId":"short"}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                documentError(
                    identifier = "changeDefaultWorkspace_BadRequest",
                    summary = "기본 워크스페이스 변경",
                    description = "현재 사용자의 기본 워크스페이스를 변경한다.",
                    requestSchema = "ChangeDefaultWorkspaceRequest",
                    requestFields = listOf(workspaceIdRequestField()),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `기본 워크스페이스를 찾을 수 없으면 핵심 예외를 응답한다`() {
        every {
            changeDefaultWorkspaceService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID)
        } throws WorkspaceNotFoundException()

        documentChangeDefaultWorkspaceError(
            identifier = "changeDefaultWorkspace_WorkspaceNotFoundException",
            expectedCode = "WORKSPACE_NOT_FOUND",
        )
    }

    @Test
    @WithMockMember
    fun `기본 워크스페이스 변경 사용자를 찾을 수 없으면 핵심 예외를 응답한다`() {
        every {
            changeDefaultWorkspaceService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID)
        } throws UserNotFoundException()

        documentChangeDefaultWorkspaceError(
            identifier = "changeDefaultWorkspace_UserNotFoundException",
            expectedCode = "USER_NOT_FOUND",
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

    private fun documentChangeDefaultWorkspaceError(identifier: String, expectedCode: String) {
        mockMvc.perform(
            put("/v1/users/me/default-workspace")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content("""{"workspaceId":"${DocsFixtures.WORKSPACE_ID}"}"""),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value(expectedCode))
            .andDo(
                documentError(
                    identifier = identifier,
                    summary = "기본 워크스페이스 변경",
                    description = "현재 사용자의 기본 워크스페이스를 변경한다.",
                    requestSchema = "ChangeDefaultWorkspaceRequest",
                    requestFields = listOf(workspaceIdRequestField()),
                ),
            )
    }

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
                example = "OWNER",
                enumValues = WorkspaceMemberRole.entries.map { it.name },
            ),
        fieldWithPath("$prefix.isDefault")
            .description("현재 사용자의 기본 워크스페이스 여부")
            .docsField(JsonFieldType.BOOLEAN, example = false),
    )

    private fun workspaceIdRequestField(): FieldDescriptor = fieldWithPath("workspaceId")
        .description("워크스페이스의 13자리 TSID")
        .docsField(
            JsonFieldType.STRING,
            example = DocsFixtures.WORKSPACE_ID,
            pattern = DocsFixtures.TSID_PATTERN,
            minLength = 13,
            maxLength = 13,
        )

    private fun workspaceIdResponseField(path: String): FieldDescriptor = fieldWithPath(path)
        .description("워크스페이스의 13자리 TSID")
        .docsField(
            JsonFieldType.STRING,
            example = DocsFixtures.WORKSPACE_ID,
            pattern = DocsFixtures.TSID_PATTERN,
            minLength = 13,
            maxLength = 13,
        )

    private fun workspaceIdParameter() = parameterWithName("workspaceId")
        .description("워크스페이스의 13자리 TSID")
        .docsParameter(
            example = DocsFixtures.WORKSPACE_ID,
            pattern = DocsFixtures.TSID_PATTERN,
            minLength = 13,
            maxLength = 13,
        )

    private fun createWorkspaceResult() = CreateWorkspaceResult(
        workspaceId = DocsFixtures.WORKSPACE_ID,
        name = DocsFixtures.WORKSPACE_NAME,
        description = DocsFixtures.WORKSPACE_DESCRIPTION,
        role = WorkspaceMemberRole.OWNER,
        isDefault = false,
    )

    private fun workspaceProjection() = WorkspaceSummaryProjection(
        workspaceId = DocsFixtures.WORKSPACE_ID,
        name = DocsFixtures.WORKSPACE_NAME,
        description = DocsFixtures.WORKSPACE_DESCRIPTION,
        role = WorkspaceMemberRole.OWNER,
        isDefault = false,
    )
}
