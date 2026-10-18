package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.project.application.AddProjectTermService
import com.heymoa.project.application.DeleteProjectTermService
import com.heymoa.project.application.GetProjectTermsService
import com.heymoa.project.application.dto.AddProjectTermCommand
import com.heymoa.project.application.dto.AddedProjectTerm
import com.heymoa.project.application.dto.ProjectTermResult
import com.heymoa.project.application.dto.ProjectTermsResult
import com.heymoa.project.application.exception.TermInWorkspaceException
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.application.exception.TermLimitExceededException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.every
import io.mockk.just
import io.mockk.runs
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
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
import org.springframework.restdocs.snippet.Snippet
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class ProjectTermControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var getProjectTermsService: GetProjectTermsService

    @Autowired
    private lateinit var addProjectTermService: AddProjectTermService

    @Autowired
    private lateinit var deleteProjectTermService: DeleteProjectTermService

    @Test
    @WithMockMember
    fun `프로젝트 용어 목록을 조회한다`() {
        every {
            getProjectTermsService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID, DocsFixtures.PROJECT_ID)
        } returns
            ProjectTermsResult(listOf(termResult()), 200)

        mockMvc.perform(getTerms())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.terms[0].termId").value(DocsFixtures.TERM_ID))
            .andExpect(jsonPath("$.data.limit").value(200))
            .andDo(
                document(
                    identifier = "getProjectTerms_Success",
                    resourceDetails = resource(
                        GET_SUMMARY,
                        GET_DESCRIPTION,
                        responseSchema = "ProjectTermListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), projectIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.terms")
                                    .description("더한 순서의 용어 목록")
                                    .docsField(JsonFieldType.ARRAY),
                                *termFields("data.terms[]").toTypedArray(),
                                fieldWithPath("data.limit")
                                    .description("프로젝트 사전에 둘 수 있는 용어 개수 한도")
                                    .docsField(JsonFieldType.NUMBER, example = 100, format = "int32"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `프로젝트 용어를 더한다`() {
        every { addProjectTermService(addCommand()) } returns AddedProjectTerm(termResult(), created = true)

        mockMvc.perform(addTerm())
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.termId").value(DocsFixtures.TERM_ID))
            .andDo(addDocument("addProjectTerm_Success"))

        verify(exactly = 1) { addProjectTermService(addCommand()) }
    }

    @Test
    @WithMockMember
    fun `이미 있는 프로젝트 용어를 다시 더하면 그 항목을 돌려준다`() {
        every { addProjectTermService(addCommand()) } returns AddedProjectTerm(termResult(), created = false)

        mockMvc.perform(addTerm())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.termId").value(DocsFixtures.TERM_ID))
            .andDo(addDocument("addProjectTerm_AlreadyExists"))
    }

    @Test
    @WithMockMember
    fun `프로젝트 용어를 지운다`() {
        every {
            deleteProjectTermService(
                DocsFixtures.MEMBER_ID,
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.PROJECT_ID,
                DocsFixtures.TERM_ID,
            )
        } just runs

        mockMvc.perform(deleteTerm())
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "deleteProjectTerm_Success",
                    resourceDetails = resource(DELETE_SUMMARY, DELETE_DESCRIPTION),
                    snippets = arrayOf(pathParameters(workspaceIdParameter(), projectIdParameter(), termIdParameter())),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `용어 요청이 유효하지 않으면 잘못된 요청을 응답한다`() {
        listOf("""{"term":""}""", """{"term":"${"가".repeat(41)}"}""").forEach {
            mockMvc.perform(addTerm(it))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
        }
        mockMvc.perform(addTerm("""{"term":" "}"""))
            .andDocumentError(400, "BAD_REQUEST", "addProjectTerm_BadRequest")
        verify(exactly = 0) { addProjectTermService(any()) }
    }

    @Test
    @WithMockMember
    fun `프로젝트 용어의 찾을 수 없음과 충돌 예외를 구분해 응답한다`() {
        every { getProjectTermsService(any(), any(), any()) } throws WorkspaceNotFoundException()
        mockMvc.perform(getTerms())
            .andDocumentError(404, "WORKSPACE_NOT_FOUND", "getProjectTerms_WorkspaceNotFoundException", GET_SUMMARY)

        every { addProjectTermService(any()) } throws WorkspaceNotFoundException()
        mockMvc.perform(addTerm())
            .andDocumentError(404, "WORKSPACE_NOT_FOUND", "addProjectTerm_WorkspaceNotFoundException")

        every { addProjectTermService(any()) } throws ProjectNotFoundException()
        mockMvc.perform(addTerm())
            .andDocumentError(404, "PROJECT_NOT_FOUND", "addProjectTerm_ProjectNotFoundException")

        every { addProjectTermService(any()) } throws TermLimitExceededException()
        mockMvc.perform(addTerm())
            .andDocumentError(409, "TERM_LIMIT_EXCEEDED", "addProjectTerm_TermLimitExceededException")

        every { addProjectTermService(any()) } throws TermInWorkspaceException()
        mockMvc.perform(addTerm())
            .andDocumentError(409, "TERM_IN_WORKSPACE", "addProjectTerm_TermInWorkspaceException")

        every { deleteProjectTermService(any(), any(), any(), any()) } throws WorkspaceNotFoundException()
        mockMvc.perform(deleteTerm())
            .andDocumentError(
                404,
                "WORKSPACE_NOT_FOUND",
                "deleteProjectTerm_WorkspaceNotFoundException",
                DELETE_SUMMARY,
            )
    }

    private fun getTerms() = get(
        "/v1/workspaces/{workspaceId}/projects/{projectId}/terms",
        DocsFixtures.WORKSPACE_ID,
        DocsFixtures.PROJECT_ID,
    )
        .accept(MediaType.APPLICATION_JSON)

    private fun addTerm(content: String = """{"term":"${DocsFixtures.TERM}"}""") = post(
        "/v1/workspaces/{workspaceId}/projects/{projectId}/terms",
        DocsFixtures.WORKSPACE_ID,
        DocsFixtures.PROJECT_ID,
    )
        .contentType(MediaType.APPLICATION_JSON)
        .accept(MediaType.APPLICATION_JSON)
        .content(content)

    private fun deleteTerm() = delete(
        "/v1/workspaces/{workspaceId}/projects/{projectId}/terms/{termId}",
        DocsFixtures.WORKSPACE_ID,
        DocsFixtures.PROJECT_ID,
        DocsFixtures.TERM_ID,
    )
        .accept(MediaType.APPLICATION_JSON)

    private fun addCommand() = AddProjectTermCommand(
        DocsFixtures.MEMBER_ID,
        DocsFixtures.WORKSPACE_ID,
        DocsFixtures.PROJECT_ID,
        DocsFixtures.TERM,
    )

    private fun termResult() = ProjectTermResult(DocsFixtures.TERM_ID, DocsFixtures.TERM, inWorkspace = false)

    private fun addDocument(identifier: String) = document(
        identifier = identifier,
        resourceDetails = resource(ADD_SUMMARY, ADD_DESCRIPTION, "TermRequest", "ProjectTermResponse"),
        snippets = arrayOf(
            pathParameters(workspaceIdParameter(), projectIdParameter()),
            requestFields(*termRequestFields().toTypedArray()),
            responseFields(
                *AppResponseDocumentation.successResponseFields(*termFields("data").toTypedArray()).toTypedArray(),
            ),
        ),
    )

    private fun ResultActions.andDocumentError(
        status: Int,
        code: String,
        identifier: String,
        summary: String = ADD_SUMMARY,
    ): ResultActions = andExpect(status().`is`(status))
        .andExpect(jsonPath("$.error.code").value(code))
        .andDo(
            document(
                identifier = identifier,
                resourceDetails = when (summary) {
                    GET_SUMMARY -> resource(GET_SUMMARY, GET_DESCRIPTION, responseSchema = "AppErrorResponse")
                    DELETE_SUMMARY -> resource(DELETE_SUMMARY, DELETE_DESCRIPTION, responseSchema = "AppErrorResponse")
                    else -> resource(ADD_SUMMARY, ADD_DESCRIPTION, "TermRequest", "AppErrorResponse")
                },
                snippets = buildList<Snippet> {
                    add(
                        pathParameters(
                            *listOfNotNull(
                                workspaceIdParameter(),
                                projectIdParameter(),
                                termIdParameter().takeIf { summary == DELETE_SUMMARY },
                            ).toTypedArray(),
                        ),
                    )
                    if (summary == ADD_SUMMARY) add(requestFields(*termRequestFields().toTypedArray()))
                    add(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()))
                }.toTypedArray(),
            ),
        )

    private fun resource(
        summary: String,
        description: String,
        requestSchema: String? = null,
        responseSchema: String? = null,
    ) = resourceDetails()
        .tag("Project Terms")
        .summary(summary)
        .description(description)
        .apply {
            requestSchema?.let { requestSchema(Schema(it)) }
            responseSchema?.let { responseSchema(Schema(it)) }
        }

    private fun termRequestFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("term")
            .description("용어. 앞뒤 공백·줄바꿈은 지우고 대소문자를 무시해 같은 용어를 하나로 본다")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.TERM, minLength = 1, maxLength = 40),
    )

    private fun termFields(prefix: String): List<FieldDescriptor> = listOf(
        tsidField("$prefix.termId", "용어의 13자리 TSID", DocsFixtures.TERM_ID),
        fieldWithPath("$prefix.term")
            .description("사용자가 쓴 표기의 용어")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.TERM, maxLength = 40),
        fieldWithPath("$prefix.inWorkspace")
            .description("워크스페이스 사전에도 같은 용어가 있는지. 있으면 프로젝트에서 지워도 연결에는 계속 실린다")
            .docsField(JsonFieldType.BOOLEAN, example = false),
    )

    private fun workspaceIdParameter() = tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID)

    private fun projectIdParameter() = tsidParameter("projectId", "프로젝트의 13자리 TSID", DocsFixtures.PROJECT_ID)

    private fun termIdParameter() = tsidParameter("termId", "용어의 13자리 TSID", DocsFixtures.TERM_ID)

    private companion object {
        const val GET_SUMMARY = "프로젝트 용어 목록 조회"
        const val GET_DESCRIPTION = "프로젝트 전사 용어 사전을 더한 순서로 조회한다. 멤버 전원이 읽는다."
        const val ADD_SUMMARY = "프로젝트 용어 추가"
        const val ADD_DESCRIPTION =
            "프로젝트 전사 용어 사전에 용어를 더한다. 멱등이다 — 같은 용어(대소문자 무시)가 이미 있으면 새로 만들지 않고 그 항목을 200 으로 돌려준다."
        const val DELETE_SUMMARY = "프로젝트 용어 삭제"
        const val DELETE_DESCRIPTION = "프로젝트 전사 용어 사전에서 용어를 지운다. 이미 없어도 204 다."
    }
}
