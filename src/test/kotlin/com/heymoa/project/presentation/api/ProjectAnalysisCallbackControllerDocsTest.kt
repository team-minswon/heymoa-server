package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.project.application.ReceiveProjectComparisonCallbackService
import com.heymoa.project.application.ReceiveProjectSummaryCallbackService
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.ProjectAnalysisOutcome
import com.heymoa.project.domain.ProjectAnalysisRunStatus
import com.heymoa.project.domain.ProjectSummarySection
import com.heymoa.project.domain.ProjectSummarySourceType
import com.heymoa.project.infra.ai.ProjectAnalysisResponseReader
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.ninjasquad.springmockk.MockkBean
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.snippet.Snippet
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(ProjectAnalysisCallbackController::class)
@Import(ProjectAnalysisCallbackReader::class, ProjectAnalysisResponseReader::class)
class ProjectAnalysisCallbackControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var receive: ReceiveProjectSummaryCallbackService

    @MockkBean
    private lateinit var failures: ReceiveProjectComparisonCallbackService

    private val description = "요약·비교 종결 결과를 보관 요청에 연결합니다. 저장 커밋 후 204이며 같은 결과 재전달도 204입니다. " +
        "요청·실행·기존 결과 불일치는 409, 잘못된 결과 형식이나 출처는 400입니다. " +
        "오래된 요청의 결과는 보관하되 최신 생성 상태를 덮지 않습니다. 비교 성공도 미승인 제안으로만 보관하며 승인 지식은 수정하지 않습니다."

    @Test
    fun `비교 성공의 관계와 명시 효과를 문서화합니다`() {
        every { failures(DocsFixtures.ANALYSIS_ID, any()) } just Runs
        val body = objectMapper.readTree(
            requireNotNull(
                javaClass.getResource("/fixtures/project-ready-comparison-exchange/callback.json"),
            ).readText(),
        ) as ObjectNode
        body.put("requestId", DocsFixtures.ANALYSIS_ID)
        perform("Comparison_Success", body)
        verify(exactly = 1) { failures(DocsFixtures.ANALYSIS_ID, match { it.callbackBody == body.toString() }) }
    }

    @Test
    fun `설명 및 승인 근거를 포함한 성공 종결을 문서화합니다`() {
        every { receive(DocsFixtures.ANALYSIS_ID, any()) } just Runs
        val body = success()
        (body["result"]["statements"][0] as ObjectNode).withArray("sources").addObject().apply {
            put("type", "APPROVED")
            putObject("item").put("type", "APPROVED").put("itemId", DocsFixtures.PROJECT_ID).put("revision", 1)
            putArray("evidence").add(DocsFixtures.NOTE_ID)
        }
        perform("Success", body)
        verify(exactly = 1) {
            receive(DocsFixtures.ANALYSIS_ID, match { it.callbackBody == body.toString() })
        }
    }

    @Test
    fun `실행이나 보관 결과 불일치를 문서화합니다`() {
        every { receive(DocsFixtures.ANALYSIS_ID, any()) } throws ProjectKnowledgeConflictException()
        perform("ProjectKnowledgeConflictException", success(), 409, "PROJECT_KNOWLEDGE_CONFLICT")
    }

    @Test
    fun `보관 요청이 없는 경우를 문서화합니다`() {
        every { receive(DocsFixtures.ANALYSIS_ID, any()) } throws ProjectNotFoundException()
        perform("ProjectNotFoundException", success(), 404, "PROJECT_NOT_FOUND")
    }

    @Test
    fun `보관 원본 복구 불가를 문서화합니다`() {
        every { receive(DocsFixtures.ANALYSIS_ID, any()) } throws ProjectKnowledgeUnavailableException()
        perform("ProjectKnowledgeUnavailableException", success(), 503, "PROJECT_KNOWLEDGE_UNAVAILABLE")
    }

    @Test
    fun `미종결 입력은 저장 서비스를 호출하지 않습니다`() {
        perform("BadRequest", success().put("status", "RUNNING"), 400, "BAD_REQUEST")
        verify(exactly = 0) { receive(any(), any()) }
    }

    @Test
    fun `내부 인증이 없으면 저장 서비스를 호출하지 않습니다`() {
        perform("Unauthorized", success(), 401, "UNAUTHORIZED", authenticated = false)
        verify(exactly = 0) { receive(any(), any()) }
    }

    private fun perform(
        suffix: String,
        body: ObjectNode,
        httpStatus: Int = 204,
        errorCode: String? = null,
        authenticated: Boolean = true,
    ) {
        val request = post("/internal/v1/callbacks/project-analyses/{requestId}", DocsFixtures.ANALYSIS_ID)
            .contentType(MediaType.APPLICATION_JSON).content(body.toString())
        if (authenticated) request.header("X-Internal-Token", "test-internal-token")
        val result = mockMvc.perform(request).andExpect(status().`is`(httpStatus))
        val snippets = mutableListOf<Snippet>(
            pathParameters(tsidParameter("requestId", "보관 요청 식별자", DocsFixtures.ANALYSIS_ID)),
            requestFields(fields() + ProjectComparisonDocumentation.fields()),
        )
        val details = resourceDetails().tag("ProjectAnalysisCallback").summary("프로젝트 분석 종결 callback")
            .description(description).requestSchema(Schema("ProjectAnalysisCallbackRequest"))
        if (errorCode == null) {
            result.andExpect(content().string(""))
        } else {
            result.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error.code").value(errorCode))
            details.responseSchema(Schema("ErrorResponse"))
            snippets.add(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()))
        }
        result.andDo(document("projectSummaryCallback_$suffix", details, snippets = snippets.toTypedArray()))
    }

    private fun fields() = listOf(
        tsidField("requestId", "경로와 같은 보관 요청", DocsFixtures.ANALYSIS_ID),
        tsidField("runId", "AI 실행", DocsFixtures.NOTE_ID),
        tsidField("projectId", "보관 원본의 프로젝트", DocsFixtures.PROJECT_ID),
        fieldWithPath("noteId").description("요약 요청에서는 null, 비교는 보관 요청의 회의 ID")
            .docsField(JsonFieldType.STRING, optional = true, nullable = true, contractRequired = true),
        fieldWithPath("inputVersion").description("AI가 발급한 입력 버전")
            .docsField(JsonFieldType.STRING, minLength = 1),
        fieldWithPath("previousRunId").description("현재 요약·비교 요청에서는 null")
            .docsField(JsonFieldType.STRING, optional = true, nullable = true, contractRequired = true),
        fieldWithPath("purpose").description("보관 요청의 목적")
            .docsField(
                JsonFieldType.STRING,
                enumValues = com.heymoa.project.domain.ProjectAnalysisPurpose.entries.map {
                    it.name
                },
            ),
        fieldWithPath("status").description("종결 상태")
            .docsField(JsonFieldType.STRING, enumValues = listOf(ProjectAnalysisRunStatus.TERMINAL.name)),
        fieldWithPath("outcome").description("실행 결과")
            .docsField(
                JsonFieldType.STRING,
                enumValues = listOf(ProjectAnalysisOutcome.SUCCEEDED.name, ProjectAnalysisOutcome.FAILED.name),
            ),
        tsidField(
            "resultVersion",
            "성공 결과 버전. 실패 시 null",
            DocsFixtures.ANALYSIS_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
        fieldWithPath("result").description("성공 본문. 실패 시 null")
            .docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = true),
        fieldWithPath("result.statements").description("요약 문장. 근거 부족이면 빈 배열")
            .docsField(JsonFieldType.ARRAY, optional = true, contractRequired = true),
        fieldWithPath("result.statements[].section").description("요약 구분")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                enumValues = ProjectSummarySection.entries.map {
                    it.name
                },
            ),
        fieldWithPath("result.statements[].title").description("요약 제목")
            .docsField(JsonFieldType.STRING, optional = true, contractRequired = true, minLength = 1),
        fieldWithPath("result.statements[].explanation").description("원본에 근거한 설명")
            .docsField(JsonFieldType.STRING, optional = true, contractRequired = true, minLength = 1),
        fieldWithPath("result.statements[].sources").description("문장별 출처. 하나 이상 필요합니다")
            .docsField(JsonFieldType.ARRAY, optional = true, contractRequired = true),
        fieldWithPath("result.statements[].sources[].type").description("출처 종류")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                enumValues = ProjectSummarySourceType.entries.map {
                    it.name
                },
            ),
        fieldWithPath("result.statements[].sources[].revision").description("DESCRIPTION 출처의 설명 판")
            .docsField(JsonFieldType.NUMBER, optional = true, minimum = 0, format = "int64"),
        fieldWithPath("result.statements[].sources[].item").description("APPROVED 출처의 승인 항목 참조")
            .docsField(JsonFieldType.OBJECT, optional = true),
        fieldWithPath("result.statements[].sources[].item.type").description("승인 항목 참조 구분")
            .docsField(JsonFieldType.STRING, optional = true, contractRequired = true, enumValues = listOf("APPROVED")),
        tsidField(
            "result.statements[].sources[].item.itemId",
            "승인 항목",
            DocsFixtures.PROJECT_ID,
            optional = true,
            contractRequired = true,
        ),
        fieldWithPath("result.statements[].sources[].item.revision").description("보관한 승인 항목 판")
            .docsField(JsonFieldType.NUMBER, optional = true, contractRequired = true, minimum = 1, format = "int64"),
        fieldWithPath("result.statements[].sources[].evidence").description("APPROVED 항목에 속한 근거 ID. 하나 이상 필요합니다")
            .docsField(
                JsonFieldType.ARRAY,
                optional = true,
                itemType = "string",
                itemPattern = "^[0-9A-HJKMNP-TV-Z]{13}$",
                itemExample = DocsFixtures.NOTE_ID,
            ),
        fieldWithPath("result.criteria").description("요약 판단 기준")
            .docsField(JsonFieldType.STRING, optional = true, contractRequired = true, minLength = 1),
        fieldWithPath("result.unavailableReason").description("문장이 없으면 비어 있지 않은 사유, 문장이 있으면 null")
            .docsField(JsonFieldType.STRING, optional = true, contractRequired = true, nullable = true),
        fieldWithPath("error").description("실패 오류. 성공 시 null")
            .docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = true),
        fieldWithPath("error.code").description("AI가 전달한 열린 오류 코드")
            .docsField(JsonFieldType.STRING, optional = true, contractRequired = true, minLength = 1),
        fieldWithPath("error.message").description("AI 오류 설명. 로그에는 기록하지 않습니다")
            .docsField(JsonFieldType.STRING, optional = true, contractRequired = true, minLength = 1),
    )

    private fun success(): ObjectNode = objectMapper.readTree(
        requireNotNull(javaClass.getResource("/fixtures/project-summary-exchange/callback.json")).readText(),
    ).deepCopy<ObjectNode>().apply {
        put("requestId", DocsFixtures.ANALYSIS_ID)
        put("projectId", DocsFixtures.PROJECT_ID)
        put("runId", DocsFixtures.NOTE_ID)
        put("resultVersion", DocsFixtures.ANALYSIS_ID)
    }
}
