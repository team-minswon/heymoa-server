package com.heymoa.analysis.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.analysis.application.AnalysisDispatchHandler
import com.heymoa.analysis.application.EndMeetingService
import com.heymoa.analysis.application.GetLatestAnalysisService
import com.heymoa.analysis.application.RequestAnalysisService
import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.application.exception.AnalysisInProgressException
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.analysis.application.exception.MeetingNotEndedException
import com.heymoa.analysis.application.exception.MeetingNotStartedException
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.presentation.api.NoteController
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.presentation.api.TranscriptionSessionController
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.ninjasquad.springmockk.MockkBean
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(AnalysisController::class)
class AnalysisControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var endMeetingService: EndMeetingService

    @MockkBean
    private lateinit var requestAnalysisService: RequestAnalysisService

    @MockkBean
    private lateinit var analysisDispatchHandler: AnalysisDispatchHandler

    @MockkBean
    private lateinit var getLatestAnalysisService: GetLatestAnalysisService

    @Test
    fun `회의 pause와 resume 공개 API는 없다`() {
        val paths = listOf(
            NoteController::class.java,
            AnalysisController::class.java,
            TranscriptionSessionController::class.java,
        ).flatMap { controller ->
            controller.declaredMethods.flatMap { method ->
                AnnotatedElementUtils.findMergedAnnotation(
                    method,
                    org.springframework.web.bind.annotation.RequestMapping::class.java,
                )
                    ?.path
                    ?.toList()
                    .orEmpty()
            }
        }

        assertThat(paths).noneMatch {
            it.contains("pause", ignoreCase = true) ||
                it.contains("resume", ignoreCase = true)
        }
    }

    @Test
    @WithMockMember
    fun `회의를 종료하고 분석을 시작한다`() {
        every { endMeetingService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns analysisJobResult()
        every { analysisDispatchHandler.dispatchAsync(analysisJobResult()) } just Runs

        performEndMeeting()
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.data.analysisId").value(DocsFixtures.ANALYSIS_ID))
            .andDo(
                document(
                    identifier = "endMeeting_Success",
                    resourceDetails = analysisResource(
                        "회의 종료",
                        "노트의 회의를 종료하고 분석을 시작한다. PAUSED 회의도 이 API로 종료하며 별도 pause/resume HTTP API는 없다.",
                        responseSchema = "AnalysisResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *analysisResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { endMeetingService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) }
    }

    @Test
    @WithMockMember
    fun `회의 종료의 핵심 예외를 구분해 응답한다`() {
        val cases = listOf(
            ErrorCase(NotMeetingStarterException(), 403, "NOT_MEETING_STARTER", "NotMeetingStarterException"),
            ErrorCase(MeetingAlreadyEndedException(), 409, "MEETING_ALREADY_ENDED", "MeetingAlreadyEndedException"),
            ErrorCase(MeetingNotStartedException(), 409, "MEETING_NOT_STARTED", "MeetingNotStartedException"),
            ErrorCase(
                ActiveTranscriptionSessionException(),
                409,
                "ACTIVE_TRANSCRIPTION_SESSION",
                "ActiveTranscriptionSessionException",
            ),
            ErrorCase(NoteNotFoundException(), 404, "NOTE_NOT_FOUND", "NoteNotFoundException"),
            ErrorCase(ProjectNotFoundException(), 404, "PROJECT_NOT_FOUND", "ProjectNotFoundException"),
            ErrorCase(WorkspaceNotFoundException(), 404, "WORKSPACE_NOT_FOUND", "WorkspaceNotFoundException"),
        )

        cases.forEach { case ->
            every { endMeetingService(any(), any()) } throws case.exception
            performEndMeeting().andDocumentError(
                case.status,
                case.code,
                "endMeeting_${case.suffix}",
                "회의 종료",
                "노트의 회의를 종료하고 분석을 시작한다. PAUSED 회의도 이 API로 종료하며 별도 pause/resume HTTP API는 없다.",
                pathParameters = listOf(noteIdParameter()),
            )
        }
    }

    @Test
    @WithMockMember
    fun `재분석을 요청한다`() {
        every { requestAnalysisService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns analysisJobResult()
        every { analysisDispatchHandler.dispatchAsync(analysisJobResult()) } just Runs

        performRequestAnalysis()
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.data.analysisId").value(DocsFixtures.ANALYSIS_ID))
            .andDo(
                document(
                    identifier = "requestAnalysis_Success",
                    resourceDetails = analysisResource(
                        "재분석 요청",
                        "종료된 회의의 노트를 다시 분석한다.",
                        responseSchema = "AnalysisResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *analysisResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { requestAnalysisService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) }
    }

    @Test
    @WithMockMember
    fun `재분석 요청의 핵심 예외를 구분해 응답한다`() {
        val cases = listOf(
            ErrorCase(MeetingNotEndedException(), 409, "MEETING_NOT_ENDED", "MeetingNotEndedException"),
            ErrorCase(AnalysisInProgressException(), 409, "ANALYSIS_IN_PROGRESS", "AnalysisInProgressException"),
            ErrorCase(NoteNotFoundException(), 404, "NOTE_NOT_FOUND", "NoteNotFoundException"),
            ErrorCase(ProjectNotFoundException(), 404, "PROJECT_NOT_FOUND", "ProjectNotFoundException"),
            ErrorCase(WorkspaceNotFoundException(), 404, "WORKSPACE_NOT_FOUND", "WorkspaceNotFoundException"),
        )

        cases.forEach { case ->
            every { requestAnalysisService(any(), any()) } throws case.exception
            performRequestAnalysis().andDocumentError(
                case.status,
                case.code,
                "requestAnalysis_${case.suffix}",
                "재분석 요청",
                "종료된 회의의 노트를 다시 분석한다.",
                pathParameters = listOf(noteIdParameter()),
            )
        }
    }

    @Test
    @WithMockMember
    fun `최신 분석 결과를 조회한다`() {
        every { getLatestAnalysisService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns succeededView()

        mockMvc.perform(
            get("/v1/notes/{noteId}/analyses/latest", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
            .andExpect(jsonPath("$.data.sections[0].kind").value("OVERVIEW"))
            .andExpect(jsonPath("$.data.sections[0].items[0].evidence[0].text").value("그럼 결제 쪽부터 보죠"))
            .andDo(
                document(
                    identifier = "getLatestAnalysis_Success",
                    resourceDetails = analysisResource(
                        "최신 분석 조회",
                        "노트의 최신 분석 잡 상태·결과를 조회한다 (프론트 폴링 대상).",
                        responseSchema = "AnalysisResultResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *analysisResultResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getLatestAnalysisService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) }
    }

    /**
     * **재요약이 도는 동안에도 화면은 비지 않는다.** 요약 본문은 마지막 성공본 그대로이고,
     * `retry` 만 진행 중을 말한다 — web 은 이 값으로 폴링을 이어 가고 「다시 만드는 중」 한
     * 줄을 띄운다 (APP-421).
     */
    @Test
    @WithMockMember
    fun `재요약이 도는 동안에도 마지막 성공본을 돌려준다`() {
        every { getLatestAnalysisService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns
            succeededView().copy(
                retry = AnalysisResultView.Retry(
                    DocsFixtures.ANALYSIS_ID,
                    AnalysisJobStatus.RUNNING,
                    errorCode = null,
                    errorMessage = null,
                ),
            )

        mockMvc.perform(
            get("/v1/notes/{noteId}/analyses/latest", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            // 본문은 성공본이다 — 재요약 상태가 이것을 덮지 않는다
            .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
            .andExpect(jsonPath("$.data.sections[0].items[0].content").value("결제 실패율이 3%로 올랐다"))
            .andExpect(jsonPath("$.data.retry.status").value("RUNNING"))
            .andDo(
                document(
                    identifier = "getLatestAnalysis_Retrying",
                    resourceDetails = analysisResource(
                        "최신 분석 조회",
                        "노트의 최신 분석 잡 상태·결과를 조회한다 (프론트 폴링 대상).",
                        responseSchema = "AnalysisResultResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *analysisResultResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `분석 이력이 없으면 404를 응답한다`() {
        every { getLatestAnalysisService(any(), any()) } throws AnalysisJobNotFoundException()

        mockMvc.perform(
            get("/v1/notes/{noteId}/analyses/latest", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("ANALYSIS_JOB_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getLatestAnalysis_NotFound",
                    resourceDetails = analysisResource(
                        "최신 분석 조회",
                        "노트의 최신 분석 잡 상태·결과를 조회한다 (프론트 폴링 대상).",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun performEndMeeting(): ResultActions = mockMvc.perform(
        post("/v1/notes/{noteId}/meeting-end", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
    )

    private fun performRequestAnalysis(): ResultActions = mockMvc.perform(
        post("/v1/notes/{noteId}/analyses", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
    )

    private fun ResultActions.andDocumentError(
        status: Int,
        code: String,
        identifier: String,
        summary: String,
        description: String,
        pathParameters: List<ParameterDescriptor> = emptyList(),
    ): ResultActions = andExpect(status().`is`(status))
        .andExpect(jsonPath("$.error.code").value(code))
        .andDo(
            document(
                identifier = identifier,
                resourceDetails = analysisResource(summary, description, responseSchema = "AppErrorResponse"),
                snippets = arrayOf(
                    pathParameters(*pathParameters.toTypedArray()),
                    responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                ),
            ),
        )

    private fun analysisResource(
        summary: String,
        description: String,
        requestSchema: String? = null,
        responseSchema: String? = null,
    ) = resourceDetails()
        .tag("Analysis")
        .summary(summary)
        .description(description)
        .apply {
            requestSchema?.let { requestSchema(Schema(it)) }
            responseSchema?.let { responseSchema(Schema(it)) }
        }

    private fun analysisResponseFields(prefix: String) = listOf(
        tsidField("$prefix.analysisId", "분석 잡의 13자리 TSID", DocsFixtures.ANALYSIS_ID),
        tsidField("$prefix.noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID),
        fieldWithPath("$prefix.status")
            .description("분석 잡 상태")
            .docsField(
                JsonFieldType.STRING,
                example = "PENDING",
                enumValues = AnalysisJobStatus.entries.map { it.name },
            ),
    )

    private fun analysisResultResponseFields(prefix: String) = listOf(
        tsidField("$prefix.analysisId", "분석 잡의 13자리 TSID", DocsFixtures.ANALYSIS_ID),
        tsidField("$prefix.noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID),
        fieldWithPath("$prefix.status")
            .description("분석 잡 상태")
            .docsField(
                JsonFieldType.STRING,
                example = "SUCCEEDED",
                enumValues = AnalysisJobStatus.entries.map { it.name },
            ),
        fieldWithPath("$prefix.sections")
            .description("SUCCEEDED면 OVERVIEW → ACTION_ITEM → DECISION 세 섹션, 그 밖에는 빈 배열")
            .docsField(JsonFieldType.ARRAY),
        fieldWithPath("$prefix.sections[].kind")
            .description("항목 종류")
            .docsField(
                JsonFieldType.STRING,
                example = "OVERVIEW",
                enumValues = MeetingItemKind.entries.map { it.name },
            ),
        fieldWithPath("$prefix.sections[].items")
            .description("그 섹션의 항목. 뽑을 것이 없었으면 빈 배열")
            .docsField(JsonFieldType.ARRAY),
        tsidField("$prefix.sections[].items[].itemId", "항목의 13자리 TSID", DocsFixtures.MEETING_ITEM_ID),
        fieldWithPath("$prefix.sections[].items[].content")
            .description("항목 본문 한 줄")
            .docsField(JsonFieldType.STRING, example = "결제 실패율이 3%로 올랐다"),
        fieldWithPath("$prefix.sections[].items[].evidence")
            .description("이 항목이 나온 전사 줄. 최대 3개, 근거를 못 찾았으면 빈 배열")
            .docsField(JsonFieldType.ARRAY),
        tsidField(
            "$prefix.sections[].items[].evidence[].segmentId",
            "전사 세그먼트의 13자리 TSID",
            DocsFixtures.SEGMENT_ID,
        ),
        fieldWithPath("$prefix.sections[].items[].evidence[].text")
            .description("그 세그먼트의 발화. `transcript_segments` join 결과이고 저장된 사본이 아니다")
            .docsField(JsonFieldType.STRING, example = "그럼 결제 쪽부터 보죠"),
        fieldWithPath("$prefix.sections[].items[].evidence[].startedAtMs")
            .description("전사 세션 시작 기준 offset (ms)")
            .docsField(JsonFieldType.NUMBER, example = "252000"),
        fieldWithPath("$prefix.sections[].items[].sourceCandidates").optional()
            .description("이 항목이 요청 원장에서 채택한 후보 revision. 없으면 필드를 생략한다")
            .docsField(JsonFieldType.ARRAY),
        fieldWithPath("$prefix.sections[].items[].sourceCandidates[].candidateId").optional()
            .description("채택 후보의 13자리 TSID")
            .docsField(JsonFieldType.STRING, example = "0K9GVJT2C4Q2B"),
        fieldWithPath("$prefix.sections[].items[].sourceCandidates[].revision").optional()
            .description("채택 후보 revision")
            .docsField(JsonFieldType.NUMBER, format = "int64", example = 9),
        fieldWithPath("$prefix.errorCode")
            .description("에러 코드 (FAILED일 때)")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                example = "ANALYSIS_TIMEOUT",
            ),
        fieldWithPath("$prefix.errorMessage")
            .description("에러 메시지 (FAILED일 때)")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                example = "분석이 제한 시간을 초과했습니다.",
            ),
        // 요약은 언제나 마지막 성공본 하나다. 재요약은 내용 없이 상태만 실려 온다 (APP-421)
        fieldWithPath("$prefix.retry")
            .description("이 요약보다 나중에 시도된 재요약의 상태. 진행 중이거나 실패했을 때만 온다")
            // **contractRequired 를 안 붙인다.** 재요약을 건 적이 없으면 없는 값이라,
            // 필수로 만들면 모든 클라이언트와 목이 이 필드를 들고 다녀야 한다
            .docsField(JsonFieldType.OBJECT, optional = true, nullable = true),
        tsidField(
            "$prefix.retry.analysisId",
            "재요약 잡의 13자리 TSID",
            DocsFixtures.ANALYSIS_ID,
            optional = true,
            contractRequired = true,
        ),
        fieldWithPath("$prefix.retry.status")
            .description("재요약 상태. 성공하면 그것이 요약 본문이 되므로 SUCCEEDED 는 여기 오지 않는다")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                example = "RUNNING",
                enumValues = listOf(
                    AnalysisJobStatus.PENDING.name,
                    AnalysisJobStatus.RUNNING.name,
                    AnalysisJobStatus.FAILED.name,
                ),
            ),
        fieldWithPath("$prefix.retry.errorCode")
            .description("재요약 에러 코드 (FAILED일 때)")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                example = "ANALYSIS_TIMEOUT",
            ),
        fieldWithPath("$prefix.retry.errorMessage")
            .description("재요약 에러 메시지 (FAILED일 때)")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                example = "분석이 제한 시간을 초과했습니다.",
            ),
    )

    /**
     * **세 섹션이 다 나가고, 그중 하나는 근거가 비어 있다.**
     *
     * 근거 0개를 예시에 넣는 이유는 그것이 정상 상태이기 때문이다 — AI가 근거를 특정하지
     * 못해도 항목을 버리지 않는다(S-022). 예시가 전부 근거를 갖고 있으면 web이 빈 배열
     * 경로를 안 만든다.
     */
    private fun succeededView() = AnalysisResultView(
        DocsFixtures.ANALYSIS_ID,
        DocsFixtures.NOTE_ID,
        AnalysisJobStatus.SUCCEEDED,
        sections = listOf(
            AnalysisResultView.Section(
                MeetingItemKind.OVERVIEW,
                listOf(
                    AnalysisResultView.Item(
                        DocsFixtures.MEETING_ITEM_ID,
                        "결제 실패율이 3%로 올랐다",
                        listOf(
                            AnalysisResultView.Evidence(
                                DocsFixtures.SEGMENT_ID,
                                "그럼 결제 쪽부터 보죠",
                                252_000,
                            ),
                        ),
                    ),
                ),
            ),
            AnalysisResultView.Section(
                MeetingItemKind.ACTION_ITEM,
                listOf(
                    AnalysisResultView.Item(
                        DocsFixtures.MEETING_ITEM_ID,
                        "이번 주 안에 원인을 좁힌다",
                        emptyList(),
                    ),
                ),
            ),
            AnalysisResultView.Section(MeetingItemKind.DECISION, emptyList()),
        ),
        errorCode = null,
        errorMessage = null,
    )

    private fun noteIdParameter() = tsidParameter("noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID)

    private fun analysisJobResult() = AnalysisJobResult(
        DocsFixtures.ANALYSIS_ID,
        DocsFixtures.NOTE_ID,
        AnalysisJobStatus.PENDING,
    )

    private data class ErrorCase(val exception: RuntimeException, val status: Int, val code: String, val suffix: String)
}
