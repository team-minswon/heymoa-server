package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.project.application.CreateProjectService
import com.heymoa.project.application.DeleteProjectService
import com.heymoa.project.application.GetProjectService
import com.heymoa.project.application.GetProjectsService
import com.heymoa.project.application.UpdateProjectService
import com.heymoa.project.application.dto.CreateProjectCommand
import com.heymoa.project.application.dto.ProjectProjection
import com.heymoa.project.application.dto.ProjectResult
import com.heymoa.project.application.dto.UpdateProjectCommand
import com.heymoa.project.application.exception.ProjectHasNotesException
import com.heymoa.project.application.exception.ProjectNotFoundException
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
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.just
import io.mockk.runs
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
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
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.snippet.Snippet
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(ProjectController::class)
class ProjectControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var createProjectService: CreateProjectService

    @MockkBean
    private lateinit var getProjectsService: GetProjectsService

    @MockkBean
    private lateinit var getProjectService: GetProjectService

    @MockkBean
    private lateinit var updateProjectService: UpdateProjectService

    @MockkBean
    private lateinit var deleteProjectService: DeleteProjectService

    @Test
    @WithMockMember
    fun `프로젝트를 생성한다`() {
        every { createProjectService(createCommand()) } returns projectResult()

        performCreateProject()
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.projectId").value(DocsFixtures.PROJECT_ID))
            .andDo(
                document(
                    identifier = "createProject_Success",
                    resourceDetails = projectResource(
                        "프로젝트 생성",
                        "워크스페이스에 새 프로젝트를 생성한다.",
                        "ProjectRequest",
                        "ProjectResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        requestFields(*projectRequestFields().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *projectResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { createProjectService(createCommand()) }
    }

    @Test
    @WithMockMember
    fun `프로젝트 목록을 조회한다`() {
        every {
            getProjectsService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID)
        } returns listOf(projectProjection())

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/projects", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.projects[0].projectId").value(DocsFixtures.PROJECT_ID))
            .andDo(
                document(
                    identifier = "getProjects_Success",
                    resourceDetails = projectResource(
                        "프로젝트 목록 조회",
                        "워크스페이스의 프로젝트 목록을 조회한다.",
                        responseSchema = "ProjectListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.projects")
                                    .description("프로젝트 목록")
                                    .docsField(JsonFieldType.ARRAY),
                                *projectResponseFields("data.projects[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `프로젝트를 조회한다`() {
        every {
            getProjectService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID, DocsFixtures.PROJECT_ID)
        } returns projectProjection()

        performGetProject()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.projectId").value(DocsFixtures.PROJECT_ID))
            .andDo(
                document(
                    identifier = "getProject_Success",
                    resourceDetails = projectResource(
                        "프로젝트 조회",
                        "워크스페이스의 프로젝트를 조회한다.",
                        responseSchema = "ProjectResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), projectIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *projectResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `프로젝트를 수정한다`() {
        every { updateProjectService(updateCommand()) } returns projectResult()

        performUpdateProject()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.projectId").value(DocsFixtures.PROJECT_ID))
            .andDo(
                document(
                    identifier = "updateProject_Success",
                    resourceDetails = projectResource(
                        "프로젝트 수정",
                        "프로젝트 이름과 설명을 수정한다.",
                        "ProjectRequest",
                        "ProjectResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), projectIdParameter()),
                        requestFields(*projectRequestFields().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *projectResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `프로젝트를 삭제한다`() {
        every {
            deleteProjectService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID, DocsFixtures.PROJECT_ID)
        } just runs

        performDeleteProject()
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "deleteProject_Success",
                    resourceDetails = projectResource(
                        "프로젝트 삭제",
                        "관리자 권한으로 노트가 없는 프로젝트를 삭제한다.",
                    ),
                    snippets = arrayOf(pathParameters(workspaceIdParameter(), projectIdParameter())),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `프로젝트 본문 요청이 유효하지 않으면 잘못된 요청을 응답한다`() {
        performCreateProject("""{"name":"","description":null}""")
            .andDocumentError(
                status = 400,
                code = "BAD_REQUEST",
                identifier = "createProject_BadRequest",
                summary = "프로젝트 생성",
                description = "워크스페이스에 새 프로젝트를 생성한다.",
                requestSchema = "ProjectRequest",
                pathParameters = listOf(workspaceIdParameter()),
                requestFields = projectRequestFields(),
            )

        performUpdateProject("""{"name":"","description":null}""")
            .andDocumentError(
                status = 400,
                code = "BAD_REQUEST",
                identifier = "updateProject_BadRequest",
                summary = "프로젝트 수정",
                description = "프로젝트 이름과 설명을 수정한다.",
                requestSchema = "ProjectRequest",
                pathParameters = projectPathParameters(),
                requestFields = projectRequestFields(),
            )
    }

    @Test
    @WithMockMember
    fun `프로젝트 경로 식별자가 유효하지 않으면 잘못된 요청을 응답한다`() {
        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/projects", "short").accept(MediaType.APPLICATION_JSON),
        ).andDocumentError(
            400,
            "BAD_REQUEST",
            "getProjects_BadRequest",
            "프로젝트 목록 조회",
            "워크스페이스의 프로젝트 목록을 조회한다.",
            pathParameters = listOf(workspaceIdParameter()),
        )

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/projects/{projectId}", DocsFixtures.WORKSPACE_ID, "short")
                .accept(MediaType.APPLICATION_JSON),
        ).andDocumentError(
            400,
            "BAD_REQUEST",
            "getProject_BadRequest",
            "프로젝트 조회",
            "워크스페이스의 프로젝트를 조회한다.",
            pathParameters = projectPathParameters(),
        )

        mockMvc.perform(
            delete("/v1/workspaces/{workspaceId}/projects/{projectId}", DocsFixtures.WORKSPACE_ID, "short")
                .accept(MediaType.APPLICATION_JSON),
        ).andDocumentError(
            400,
            "BAD_REQUEST",
            "deleteProject_BadRequest",
            "프로젝트 삭제",
            "관리자 권한으로 노트가 없는 프로젝트를 삭제한다.",
            pathParameters = projectPathParameters(),
        )
    }

    @Test
    @WithMockMember
    fun `프로젝트 생성과 목록 조회에서 워크스페이스를 찾을 수 없으면 핵심 예외를 응답한다`() {
        every { createProjectService(any()) } throws WorkspaceNotFoundException()
        performCreateProject().andDocumentError(
            404,
            "WORKSPACE_NOT_FOUND",
            "createProject_WorkspaceNotFoundException",
            "프로젝트 생성",
            "워크스페이스에 새 프로젝트를 생성한다.",
            "ProjectRequest",
            listOf(workspaceIdParameter()),
            projectRequestFields(),
        )

        every { getProjectsService(any(), any()) } throws WorkspaceNotFoundException()
        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/projects", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        ).andDocumentError(
            404,
            "WORKSPACE_NOT_FOUND",
            "getProjects_WorkspaceNotFoundException",
            "프로젝트 목록 조회",
            "워크스페이스의 프로젝트 목록을 조회한다.",
            pathParameters = listOf(workspaceIdParameter()),
        )
    }

    @Test
    @WithMockMember
    fun `프로젝트 조회의 찾을 수 없음 예외를 구분해 응답한다`() {
        every { getProjectService(any(), any(), any()) } throws WorkspaceNotFoundException()
        performGetProject().andDocumentError(
            404,
            "WORKSPACE_NOT_FOUND",
            "getProject_WorkspaceNotFoundException",
            "프로젝트 조회",
            "워크스페이스의 프로젝트를 조회한다.",
            pathParameters = projectPathParameters(),
        )

        every { getProjectService(any(), any(), any()) } throws ProjectNotFoundException()
        performGetProject().andDocumentError(
            404,
            "PROJECT_NOT_FOUND",
            "getProject_ProjectNotFoundException",
            "프로젝트 조회",
            "워크스페이스의 프로젝트를 조회한다.",
            pathParameters = projectPathParameters(),
        )
    }

    @Test
    @WithMockMember
    fun `프로젝트 수정의 찾을 수 없음 예외를 구분해 응답한다`() {
        every { updateProjectService(any()) } throws WorkspaceNotFoundException()
        performUpdateProject().andDocumentError(
            404,
            "WORKSPACE_NOT_FOUND",
            "updateProject_WorkspaceNotFoundException",
            "프로젝트 수정",
            "프로젝트 이름과 설명을 수정한다.",
            "ProjectRequest",
            projectPathParameters(),
            projectRequestFields(),
        )

        every { updateProjectService(any()) } throws ProjectNotFoundException()
        performUpdateProject().andDocumentError(
            404,
            "PROJECT_NOT_FOUND",
            "updateProject_ProjectNotFoundException",
            "프로젝트 수정",
            "프로젝트 이름과 설명을 수정한다.",
            "ProjectRequest",
            projectPathParameters(),
            projectRequestFields(),
        )
    }

    @Test
    @WithMockMember
    fun `프로젝트 삭제의 권한 리소스와 충돌 예외를 구분해 응답한다`() {
        val cases = listOf(
            Triple(WorkspaceNotFoundException(), "WORKSPACE_NOT_FOUND", "WorkspaceNotFoundException"),
            Triple(WorkspaceAccessDeniedException(), "WORKSPACE_ACCESS_DENIED", "WorkspaceAccessDeniedException"),
            Triple(ProjectNotFoundException(), "PROJECT_NOT_FOUND", "ProjectNotFoundException"),
            Triple(ProjectHasNotesException(), "PROJECT_HAS_NOTES", "ProjectHasNotesException"),
        )

        cases.forEach { (exception, code, suffix) ->
            every { deleteProjectService(any(), any(), any()) } throws exception
            val expectedStatus = when (exception) {
                is WorkspaceAccessDeniedException -> 403
                is ProjectHasNotesException -> 409
                else -> 404
            }
            performDeleteProject().andDocumentError(
                expectedStatus,
                code,
                "deleteProject_$suffix",
                "프로젝트 삭제",
                "관리자 권한으로 노트가 없는 프로젝트를 삭제한다.",
                pathParameters = projectPathParameters(),
            )
        }
    }

    private fun performCreateProject(content: String = validProjectRequest()): ResultActions = mockMvc.perform(
        post("/v1/workspaces/{workspaceId}/projects", DocsFixtures.WORKSPACE_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(content),
    )

    private fun performGetProject(): ResultActions = mockMvc.perform(
        get(
            "/v1/workspaces/{workspaceId}/projects/{projectId}",
            DocsFixtures.WORKSPACE_ID,
            DocsFixtures.PROJECT_ID,
        ).accept(MediaType.APPLICATION_JSON),
    )

    private fun performUpdateProject(content: String = validProjectRequest()): ResultActions = mockMvc.perform(
        put(
            "/v1/workspaces/{workspaceId}/projects/{projectId}",
            DocsFixtures.WORKSPACE_ID,
            DocsFixtures.PROJECT_ID,
        ).contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(content),
    )

    private fun performDeleteProject(): ResultActions = mockMvc.perform(
        delete(
            "/v1/workspaces/{workspaceId}/projects/{projectId}",
            DocsFixtures.WORKSPACE_ID,
            DocsFixtures.PROJECT_ID,
        ).accept(MediaType.APPLICATION_JSON),
    )

    private fun ResultActions.andDocumentError(
        status: Int,
        code: String,
        identifier: String,
        summary: String,
        description: String,
        requestSchema: String? = null,
        pathParameters: List<ParameterDescriptor> = emptyList(),
        requestFields: List<FieldDescriptor> = emptyList(),
    ): ResultActions = andExpect(status().`is`(status))
        .andExpect(jsonPath("$.error.code").value(code))
        .andDo(
            document(
                identifier = identifier,
                resourceDetails = projectResource(
                    summary,
                    description,
                    requestSchema,
                    "AppErrorResponse",
                ),
                snippets = buildList<Snippet> {
                    if (pathParameters.isNotEmpty()) add(pathParameters(*pathParameters.toTypedArray()))
                    if (requestFields.isNotEmpty()) add(requestFields(*requestFields.toTypedArray()))
                    add(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()))
                }.toTypedArray(),
            ),
        )

    private fun projectResource(
        summary: String,
        description: String,
        requestSchema: String? = null,
        responseSchema: String? = null,
    ) = resourceDetails()
        .tag("Projects")
        .summary(summary)
        .description(description)
        .apply {
            requestSchema?.let { requestSchema(Schema(it)) }
            responseSchema?.let { responseSchema(Schema(it)) }
        }

    private fun projectRequestFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("name")
            .description("프로젝트 이름")
            .docsField(
                JsonFieldType.STRING,
                example = DocsFixtures.PROJECT_NAME,
                minLength = 1,
                maxLength = 100,
            ),
        fieldWithPath("description")
            .description("프로젝트 설명")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                example = DocsFixtures.PROJECT_DESCRIPTION,
                maxLength = 1_000,
            ),
    )

    private fun projectResponseFields(prefix: String): List<FieldDescriptor> = listOf(
        tsidField("$prefix.projectId", "프로젝트의 13자리 TSID", DocsFixtures.PROJECT_ID),
        tsidField("$prefix.workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID),
        fieldWithPath("$prefix.name")
            .description("프로젝트 이름")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.PROJECT_NAME, maxLength = 100),
        fieldWithPath("$prefix.description")
            .description("프로젝트 설명")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                example = DocsFixtures.PROJECT_DESCRIPTION,
                maxLength = 1_000,
            ),
        instantField("$prefix.createdAt", "프로젝트 생성 시각"),
        instantField("$prefix.updatedAt", "프로젝트 수정 시각"),
    )

    private fun workspaceIdParameter() = tsidParameter(
        "workspaceId",
        "워크스페이스의 13자리 TSID",
        DocsFixtures.WORKSPACE_ID,
    )

    private fun projectIdParameter() = tsidParameter(
        "projectId",
        "프로젝트의 13자리 TSID",
        DocsFixtures.PROJECT_ID,
    )

    private fun projectPathParameters() = listOf(workspaceIdParameter(), projectIdParameter())

    private fun validProjectRequest(): String = objectMapper.writeValueAsString(
        mapOf(
            "name" to DocsFixtures.PROJECT_NAME,
            "description" to DocsFixtures.PROJECT_DESCRIPTION,
        ),
    )

    private fun createCommand() = CreateProjectCommand(
        DocsFixtures.MEMBER_ID,
        DocsFixtures.WORKSPACE_ID,
        DocsFixtures.PROJECT_NAME,
        DocsFixtures.PROJECT_DESCRIPTION,
    )

    private fun updateCommand() = UpdateProjectCommand(
        DocsFixtures.MEMBER_ID,
        DocsFixtures.WORKSPACE_ID,
        DocsFixtures.PROJECT_ID,
        DocsFixtures.PROJECT_NAME,
        DocsFixtures.PROJECT_DESCRIPTION,
    )

    private fun projectResult() = ProjectResult(
        DocsFixtures.PROJECT_ID,
        DocsFixtures.WORKSPACE_ID,
        DocsFixtures.PROJECT_NAME,
        DocsFixtures.PROJECT_DESCRIPTION,
        DocsFixtures.OCCURRED_AT,
        DocsFixtures.OCCURRED_AT,
    )

    private fun projectProjection() = ProjectProjection(
        DocsFixtures.PROJECT_ID,
        DocsFixtures.WORKSPACE_ID,
        DocsFixtures.PROJECT_NAME,
        DocsFixtures.PROJECT_DESCRIPTION,
        DocsFixtures.OCCURRED_AT,
        DocsFixtures.OCCURRED_AT,
    )
}
