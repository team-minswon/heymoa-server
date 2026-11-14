package com.heymoa.workspace.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.shared.domain.RejectedTerm
import com.heymoa.shared.domain.TermRejectReason
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.AddWorkspaceTermsService
import com.heymoa.workspace.application.dto.AddWorkspaceTermsCommand
import com.heymoa.workspace.application.dto.AddedWorkspaceTerms
import com.heymoa.workspace.application.dto.WorkspaceTermResult
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class WorkspaceTermBatchDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var addWorkspaceTermsService: AddWorkspaceTermsService

    @Test
    @WithMockMember
    fun `워크스페이스 용어를 한 번에 더한다`() {
        every { addWorkspaceTermsService(command()) } returns
            AddedWorkspaceTerms(
                added = listOf(WorkspaceTermResult(DocsFixtures.TERM_ID, DocsFixtures.TERM)),
                existing = listOf(WorkspaceTermResult("0K9GVJT2C4Q23", "Kafka")),
                rejected = listOf(RejectedTerm("Redis", TermRejectReason.LIMIT)),
            )

        mockMvc.perform(batch())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.added[0].termId").value(DocsFixtures.TERM_ID))
            .andExpect(jsonPath("$.data.rejected[0].reason").value("LIMIT"))
            .andDo(
                document(
                    identifier = "addWorkspaceTerms_Success",
                    resourceDetails = resource("TermBatchRequest", "WorkspaceTermBatchResponse"),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        requestFields(termsField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath(
                                    "data.added",
                                ).description("새로 들어간 용어. 입력 순서").docsField(JsonFieldType.ARRAY),
                                tsidField("data.added[].termId", "용어의 13자리 TSID", DocsFixtures.TERM_ID),
                                fieldWithPath(
                                    "data.added[].term",
                                ).description(
                                    "사용자가 쓴 표기",
                                ).docsField(JsonFieldType.STRING, example = DocsFixtures.TERM, maxLength = 40),
                                fieldWithPath(
                                    "data.existing",
                                ).description(
                                    "이미 있던 용어(대소문자 무시). 새로 만들지 않고 기존 항목을 돌려준다",
                                ).docsField(JsonFieldType.ARRAY),
                                tsidField("data.existing[].termId", "용어의 13자리 TSID", "0K9GVJT2C4Q23"),
                                fieldWithPath(
                                    "data.existing[].term",
                                ).description(
                                    "저장된 표기",
                                ).docsField(JsonFieldType.STRING, example = "Kafka", maxLength = 40),
                                fieldWithPath(
                                    "data.rejected",
                                ).description("들어가지 못한 용어와 이유").docsField(JsonFieldType.ARRAY),
                                fieldWithPath(
                                    "data.rejected[].term",
                                ).description(
                                    "정리한 표기. BLANK 는 빈 문자열, TOO_LONG 은 앞 40자",
                                ).docsField(JsonFieldType.STRING, example = "Redis"),
                                fieldWithPath("data.rejected[].reason")
                                    .description(
                                        "LIMIT 한도(200)를 채워 못 넣음 · TOO_LONG 40자 초과 · BLANK 비어 있음",
                                    )
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "LIMIT",
                                        enumValues = TermRejectReason.entries.map { it.name },
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { addWorkspaceTermsService(command()) }
    }

    @Test
    @WithMockMember
    fun `일괄 추가 요청이 비었거나 100개를 넘으면 잘못된 요청을 응답한다`() {
        listOf("""{"terms":[]}""", """{"terms":[${(1..101).joinToString(",") { "\"a$it\"" }}]}""").forEach {
            mockMvc.perform(batch(it))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
        }
        verify(exactly = 0) { addWorkspaceTermsService(any()) }
    }

    @Test
    @WithMockMember
    fun `일괄 추가에서 워크스페이스가 없으면 찾을 수 없음을 응답한다`() {
        every { addWorkspaceTermsService(any()) } throws WorkspaceNotFoundException()
        mockMvc.perform(batch())
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
    }

    private fun batch(content: String = """{"terms":["${DocsFixtures.TERM}","Kafka","Redis"]}""") =
        post("/v1/workspaces/{workspaceId}/terms/batch", DocsFixtures.WORKSPACE_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(content)

    private fun command() = AddWorkspaceTermsCommand(
        DocsFixtures.MEMBER_ID,
        DocsFixtures.WORKSPACE_ID,
        listOf(DocsFixtures.TERM, "Kafka", "Redis"),
    )

    private fun termsField() = fieldWithPath("terms")
        .description("더할 용어 목록(1~100개). 항목마다 앞뒤 공백을 지우고 40자 초과·빈 항목은 요청을 막지 않고 rejected 로 돌려준다")
        .docsField(JsonFieldType.ARRAY)

    private fun workspaceIdParameter() = tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID)

    private fun resource(requestSchema: String, responseSchema: String) = resourceDetails()
        .tag("Workspace Terms")
        .summary("워크스페이스 용어 일괄 추가")
        .description(
            "워크스페이스 전사 용어 사전에 용어 여러 개를 한 번에 더한다. 한도를 넘어도 409 로 막지 않고 들어갈 만큼 넣은 뒤 " +
                "나머지는 rejected 에 사유와 함께 돌려준다. 이미 있던 용어는 existing 이다. 항상 200.",
        )
        .requestSchema(Schema(requestSchema))
        .responseSchema(Schema(responseSchema))
}
