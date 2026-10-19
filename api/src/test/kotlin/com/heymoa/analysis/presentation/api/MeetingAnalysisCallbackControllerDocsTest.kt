package com.heymoa.analysis.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.analysis.application.ReceiveMeetingAnalysisCallbackService
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.subsectionWithPath
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.module.kotlin.jacksonObjectMapper

class MeetingAnalysisCallbackControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var receive: ReceiveMeetingAnalysisCallbackService

    private val description = "보관한 요청의 요약·관계·담당 결과를 저장합니다(중간 결과는 누적, 종결은 마지막). " +
        "저장 커밋 후 204, 같은 결과 재전달은 204, 식별자·기존 결과 충돌은 409입니다."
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

    private fun perform(conflict: Boolean) {
        // 판 2 모양: 요청 식별 칸 없이 판·실행·입력 버전과 영역만 싣습니다. 옛 모양(판 없음)은 server ② 까지 받지만 계약에는 싣지 않습니다
        val body = mapper.readTree(
            """
            {"schemaVersion":2,"runId":"${DocsFixtures.ANALYSIS_ID}","inputVersion":"input-version","status":"TERMINAL",
             "regions":[{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"${DocsFixtures.ANALYSIS_ID}",
                         "result":{"headline":"배포 일정을 정했다","abstract":"배포 일정을 검토하고 목요일로 정했다.","agendaLinks":[],"decisions":[],"sections":[]}},
                        {"region":"RELATIONS","status":"FAILED","error":{"code":"SOURCE_BINDING_UNAVAILABLE","message":"출처 부재"}}]}
            """.trimIndent(),
        )
        mockMvc.perform(
            post("/internal/v1/callbacks/meeting-analyses/{requestId}", DocsFixtures.ANALYSIS_ID)
                .header("X-Internal-Token", "test-internal-token")
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()),
        ).andExpect(if (conflict) status().isConflict else status().isNoContent)
            .andDo(
                document(
                    identifier = "meetingAnalysisCallback_" + if (conflict) "Conflict" else "Success",
                    // 409 의 응답 스키마를 안 주면 restdocs 가 경로+해시로 이름을 지어내고,
                    // 그 이름이 같은 모양의 다른 operation 과 합쳐져 엉뚱한 곳을 가리킨다.
                    resourceDetails = resourceDetails().tag("AnalysisCallback").summary("회의 분석 종결 callback")
                        .description(description).requestSchema(Schema("MeetingAnalysisCallbackRequest"))
                        .apply { if (conflict) responseSchema(Schema("AppErrorResponse")) },
                    snippets = arrayOf(
                        pathParameters(tsidParameter("requestId", "보관한 요청 식별자", DocsFixtures.ANALYSIS_ID)),
                        requestFields(
                            fieldWithPath("schemaVersion")
                                .description("모양 판. 2 만 계약입니다")
                                .docsField(
                                    JsonFieldType.NUMBER,
                                    example = 2,
                                    format = "int32",
                                    minimum = 2,
                                    maximum = 2,
                                ),
                            tsidField("runId", "AI가 발급한 실행 식별자", DocsFixtures.ANALYSIS_ID),
                            fieldWithPath("inputVersion")
                                .description("AI가 발급한 입력 버전")
                                .docsField(JsonFieldType.STRING, minLength = 1),
                            fieldWithPath("status")
                                .description("RUNNING 은 정해진 영역만 누적해 싣고, TERMINAL 은 요청 영역을 모두 싣습니다")
                                .docsField(JsonFieldType.STRING, enumValues = listOf("RUNNING", "TERMINAL")),
                            fieldWithPath("regions")
                                .description("각 요청 영역의 성공 결과 또는 오류")
                                .type(JsonFieldType.ARRAY),
                            fieldWithPath("regions[].region")
                                .description("영역")
                                .docsField(
                                    JsonFieldType.STRING,
                                    enumValues = listOf("SUMMARY", "RELATIONS", "ITEM_ENRICHMENT"),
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
                                .description(
                                    "SUMMARY는 abstract·agendaLinks와 안건 요약, RELATIONS는 conflicts·meetingLinks를 받습니다. 새 칸과 옛 칸·배정을 함께 수용하며 원본 참조와 AI의 관계 종류를 보존합니다.",
                                )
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
                        ),
                    ),
                ),
            )
    }
}
