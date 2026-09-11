package com.heymoa.analysis.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.analysis.application.ReceiveMeetingAnalysisCallbackService
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.support.fixture.meetingAnalysisResponse
import com.ninjasquad.springmockk.MockkBean
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.subsectionWithPath
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(MeetingAnalysisCallbackController::class)
@org.springframework.context.annotation.Import(
    MeetingAnalysisCallbackReader::class,
    MeetingAnalysisResponseReader::class,
)
class MeetingAnalysisCallbackControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var receive: ReceiveMeetingAnalysisCallbackService

    private val description = "보관한 원본 또는 검토본 요청의 관계·평가 종결 결과를 저장합니다. " +
        "저장 커밋 후 204, 같은 결과 재전달은 204, 식별자·기존 결과 충돌은 409입니다. " +
        "부분 재생성은 같은 입력의 이전 종결 실행과 미요청 성공 영역의 원래 참조를 대조합니다."
    private val mapper = jacksonObjectMapper()

    @Test
    fun `실패 영역을 포함한 종결 callback을 저장합니다`() {
        every { receive(DocsFixtures.ANALYSIS_ID, any()) } just Runs
        perform(false)
        verify(exactly = 1) { receive(DocsFixtures.ANALYSIS_ID, any()) }
    }

    @Test
    fun `저장된 실행과 다른 callback은 충돌을 반환합니다`() {
        every { receive(DocsFixtures.ANALYSIS_ID, any()) } throws
            MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.CALLBACK_BODY_DIFFERENT)
        perform(true)
    }

    @Test
    fun `부분 재생성의 이전 성공 참조를 문서화합니다`() {
        every { receive(DocsFixtures.ANALYSIS_ID, any()) } just Runs
        perform(false, true)
        verify(exactly = 1) { receive(DocsFixtures.ANALYSIS_ID, any()) }
    }

    private fun perform(conflict: Boolean, partial: Boolean = false) {
        val request = """
            {"requestId":"${DocsFixtures.ANALYSIS_ID}","requestedRegions":["RELATIONS","EVALUATION"],
             "inputs":{"noteId":"${DocsFixtures.NOTE_ID}","projectId":"${DocsFixtures.PROJECT_ID}"}}
        """.trimIndent()
        val body = meetingAnalysisResponse(mapper, request, true)
        val relation = body["regions"][0] as com.fasterxml.jackson.databind.node.ObjectNode
        relation.remove("error")
        relation.put("status", "SUCCEEDED").put("resultVersion", DocsFixtures.ANALYSIS_ID)
        relation.set<JsonNode>("result", mapper.readTree("""{"contexts":[],"relations":[]}"""))
        if (partial) {
            body.put("previousRunId", DocsFixtures.NOTE_ID)
            body.putArray("requestedRegions").add("RELATIONS")
            body.putArray("regions").add(relation)
            body.putArray("retainedResults").addObject().apply {
                put("region", "EVALUATION")
                put("runId", DocsFixtures.NOTE_ID)
                put("resultVersion", DocsFixtures.PROJECT_ID)
            }
        }
        mockMvc.perform(
            post("/internal/v1/callbacks/meeting-analyses/{requestId}", DocsFixtures.ANALYSIS_ID)
                .header("X-Internal-Token", "test-internal-token")
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()),
        ).andExpect(if (conflict) status().isConflict else status().isNoContent)
            .andDo(
                document(
                    identifier = "meetingAnalysisCallback_" +
                        if (conflict) {
                            "Conflict"
                        } else if (partial) {
                            "Partial_Success"
                        } else {
                            "Success"
                        },
                    resourceDetails = resourceDetails().tag("AnalysisCallback").summary("회의 분석 종결 callback")
                        .description(description).requestSchema(Schema("MeetingAnalysisCallbackRequest")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("requestId", "보관한 요청 식별자", DocsFixtures.ANALYSIS_ID)),
                        requestFields(
                            tsidField("requestId", "경로와 같은 요청 식별자", DocsFixtures.ANALYSIS_ID),
                            tsidField("runId", "AI가 발급한 실행 식별자", DocsFixtures.ANALYSIS_ID),
                            tsidField("noteId", "요청 원본의 회의", DocsFixtures.NOTE_ID),
                            tsidField("projectId", "요청 원본의 프로젝트", DocsFixtures.PROJECT_ID),
                            fieldWithPath("inputVersion")
                                .description("AI가 발급한 입력 버전")
                                .docsField(JsonFieldType.STRING, minLength = 1),
                            tsidField(
                                "previousRunId",
                                "같은 입력의 이전 실행. 새 입력 요청에서는 null",
                                DocsFixtures.ANALYSIS_ID,
                                optional = true,
                                nullable = true,
                                contractRequired = true,
                            ),
                            fieldWithPath("status")
                                .description("종결 실행만 수신합니다")
                                .docsField(JsonFieldType.STRING, enumValues = listOf("TERMINAL")),
                            fieldWithPath("requestedRegions")
                                .description("RELATIONS, EVALUATION, SUMMARY 순서의 요청 영역")
                                .type(JsonFieldType.ARRAY),
                            fieldWithPath("regions")
                                .description("각 요청 영역의 성공 결과 또는 오류")
                                .type(JsonFieldType.ARRAY),
                            fieldWithPath("regions[].region")
                                .description("영역")
                                .docsField(
                                    JsonFieldType.STRING,
                                    enumValues = listOf("RELATIONS", "EVALUATION", "SUMMARY"),
                                ),
                            fieldWithPath("regions[].status")
                                .description("영역별 종결 상태")
                                .docsField(JsonFieldType.STRING, enumValues = listOf("SUCCEEDED", "FAILED")),
                            tsidField(
                                "regions[].resultVersion",
                                "성공 영역의 결과 버전",
                                DocsFixtures.ANALYSIS_ID,
                                optional = true,
                            ),
                            subsectionWithPath("regions[].result")
                                .description("APP-463의 영역별 본문. 원본 참조·근거를 대조하고 열린 kind·label·definitionVersion을 보존합니다.")
                                .type(JsonFieldType.OBJECT).optional(),
                            fieldWithPath("regions[].error")
                                .description("실패 영역의 오류")
                                .type(JsonFieldType.OBJECT).optional(),
                            fieldWithPath("regions[].error.code")
                                .description("AI 오류 종류")
                                .type(JsonFieldType.STRING).optional(),
                            fieldWithPath("regions[].error.message")
                                .description("오류 설명")
                                .type(JsonFieldType.STRING).optional(),
                            fieldWithPath("retainedResults")
                                .description("미요청 영역의 원래 성공 결과 참조. 새 입력 요청은 빈 배열입니다")
                                .type(JsonFieldType.ARRAY),
                            fieldWithPath("retainedResults[].region")
                                .description("미요청 성공 영역")
                                .docsField(
                                    JsonFieldType.STRING,
                                    enumValues = listOf("RELATIONS", "EVALUATION", "SUMMARY"),
                                )
                                .optional(),
                            tsidField("retainedResults[].runId", "최초 성공 실행", DocsFixtures.NOTE_ID, optional = true),
                            tsidField(
                                "retainedResults[].resultVersion",
                                "최초 성공 결과 버전",
                                DocsFixtures.PROJECT_ID,
                                optional = true,
                            ),
                        ),
                    ),
                ),
            )
    }
}
