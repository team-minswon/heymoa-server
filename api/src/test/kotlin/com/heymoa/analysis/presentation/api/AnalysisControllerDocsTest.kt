package com.heymoa.analysis.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.analysis.application.EndMeetingService
import com.heymoa.analysis.application.GetLatestAnalysisService
import com.heymoa.analysis.application.GetMeetingAnalysisFlowService
import com.heymoa.analysis.application.RequestMeetingAnalysisService
import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.application.dto.MeetingAnalysisFlowResult
import com.heymoa.analysis.application.dto.MeetingAnalysisRequestResult
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingNotStartedException
import com.heymoa.analysis.application.exception.MeetingRecordingException
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.note.application.dto.NoteParticipantInfo
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.dto.NoteUserInfo
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.presentation.api.NoteController
import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import com.heymoa.shared.application.exception.MeetingAlreadyEndedException
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.NoteDocumentation
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.presentation.api.TranscriptionSessionController
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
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

class AnalysisControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var endMeetingService: EndMeetingService

    @Autowired
    private lateinit var getLatestAnalysisService: GetLatestAnalysisService

    @Autowired
    private lateinit var getAnalysisFlowService: GetMeetingAnalysisFlowService

    @Autowired
    private lateinit var requestAnalysisService: RequestMeetingAnalysisService

    @Test
    @WithMockMember
    fun `회의 뒤 분석 흐름 상태를 조회한다`() {
        every {
            getAnalysisFlowService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID)
        } returns MeetingAnalysisFlowResult(
            MeetingAnalysisFlow(
                MeetingAnalysisFlowStatus.REVIEWABLE,
                listOf(
                    MeetingAnalysisFlow.Region(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegionState.SUCCEEDED),
                    MeetingAnalysisFlow.Region(MeetingAnalysisRegion.RELATIONS, MeetingAnalysisRegionState.SUCCEEDED),
                    MeetingAnalysisFlow.Region(
                        MeetingAnalysisRegion.ITEM_ENRICHMENT,
                        MeetingAnalysisRegionState.PENDING,
                    ),
                ),
            ),
            retryable = false,
        )

        mockMvc.perform(
            get("/v1/notes/{noteId}/analyses/flow", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("REVIEWABLE"))
            .andExpect(jsonPath("$.data.retryable").value(false))
            .andDo(
                document(
                    identifier = "getAnalysisFlow_Success",
                    resourceDetails = analysisResource(
                        "회의 뒤 분석 흐름 조회",
                        FLOW_DESCRIPTION,
                        responseSchema = "MeetingAnalysisFlowResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID),
                                fieldWithPath("data.status")
                                    .description(
                                        "흐름 상태. 다시 요청할 수 있는지는 retryable 이 정한다. DIARIZING 은 이름만 옛 것이고 " +
                                            "회의 종료 전이거나, 종료 뒤 녹음 봉인·발화 반영이 끝나지 않아 분석 입력이 준비 전인 것이다. " +
                                            "종료 뒤 analysis.request-timeout 이 지나도 준비되지 않으면 ANALYSIS_FAILED(retryable=false) 다",
                                    )
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "REVIEWABLE",
                                        enumValues = MeetingAnalysisFlowStatus.entries.map { it.name },
                                    ),
                                fieldWithPath("data.retryable")
                                    .description(
                                        "지금 분석을 다시 요청하면(POST /v1/notes/{noteId}/analyses) 서버가 받아들이는지. " +
                                            "수동 재요청과 같은 판정이다. 요청 전·분석 실패라도 분석 입력이 준비 전이면 false 이고 " +
                                            "그때 요청은 409 다. 검토 가능이면 담당·관계를 다시 보낼 수 있을 때만 true",
                                    )
                                    .type(JsonFieldType.BOOLEAN),
                                fieldWithPath("data.regions")
                                    .description("분석 영역별 진행. 분석 요청 전이면 빈 배열")
                                    .type(JsonFieldType.ARRAY),
                                fieldWithPath("data.regions[].region").description("분석 영역")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = MeetingAnalysisRegion.entries.map { it.name },
                                    ),
                                fieldWithPath("data.regions[].status")
                                    .description("그 영역의 진행. SKIPPED 는 화자 분리가 실패했거나 없어 담당을 판정하지 않은 것")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = MeetingAnalysisRegionState.entries.map { it.name },
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `분석을 다시 요청한다`() {
        every { requestAnalysisService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns
            MeetingAnalysisRequestResult(DocsFixtures.ANALYSIS_ID, MeetingAnalysisFlowStatus.ANALYZING)

        performRequestAnalysis()
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.data.requestId").value(DocsFixtures.ANALYSIS_ID))
            .andDo(
                document(
                    identifier = "requestAnalysis_Success",
                    resourceDetails = analysisResource(
                        "분석 재요청",
                        REQUEST_DESCRIPTION,
                        responseSchema = "MeetingAnalysisRequestResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID),
                                tsidField("data.requestId", "새 회의 분석 요청의 13자리 TSID", DocsFixtures.ANALYSIS_ID),
                                fieldWithPath("data.flowStatus")
                                    .description(
                                        "**요청을 보낸 뒤**의 흐름 상태. 없는 동안 화면이 다음 상태를 스스로 정해 캐시에 썼다",
                                    )
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "ANALYZING",
                                        enumValues = MeetingAnalysisFlowStatus.entries.map { it.name },
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `분석 재요청의 핵심 예외를 구분해 응답한다`() {
        val cases = listOf(
            ErrorCase(
                MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.FLOW_NOT_RETRYABLE),
                409,
                "MEETING_ANALYSIS_CONFLICT",
                "MeetingAnalysisRequestConflictException",
            ),
            ErrorCase(NoteNotFoundException(), 404, "NOTE_NOT_FOUND", "NoteNotFoundException"),
        )

        cases.forEach { case ->
            every { requestAnalysisService(any(), any()) } throws case.exception
            performRequestAnalysis().andDocumentError(
                case.status,
                case.code,
                "requestAnalysis_${case.suffix}",
                "분석 재요청",
                REQUEST_DESCRIPTION,
                pathParameters = listOf(noteIdParameter()),
            )
        }
    }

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
    fun `회의를 종료한다`() {
        every { endMeetingService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns endedNoteResult()

        performEndMeeting()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.meetingStatus").value("ENDED"))
            .andExpect(jsonPath("$.data.meetingEndedAt").value(DocsFixtures.OCCURRED_AT.toString()))
            .andDo(
                document(
                    identifier = "endMeeting_Success",
                    resourceDetails = analysisResource(
                        "회의 종료",
                        END_MEETING_DESCRIPTION,
                        responseSchema = "NoteResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *NoteDocumentation.noteResponseFields(
                                    "data",
                                    endedAtIsNull = false,
                                    activeSessionIsNull = true,
                                ).toTypedArray(),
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
            ErrorCase(MeetingAlreadyEndedException(), 409, "MEETING_ALREADY_ENDED", "MeetingAlreadyEndedException"),
            ErrorCase(MeetingNotStartedException(), 409, "MEETING_NOT_STARTED", "MeetingNotStartedException"),
            ErrorCase(MeetingRecordingException(), 409, "MEETING_RECORDING", "MeetingRecordingException"),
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
                END_MEETING_DESCRIPTION,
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

    private fun performRequestAnalysis(): ResultActions = mockMvc.perform(
        post("/v1/notes/{noteId}/analyses", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
    )

    /** 종료 직후의 노트. `meetingEndedAt` 이 찍혀 있고 상태가 ENDED 다. */
    private fun endedNoteResult() = NoteResult(
        DocsFixtures.NOTE_ID,
        DocsFixtures.PROJECT_ID,
        DocsFixtures.WORKSPACE_ID,
        DocsFixtures.PROJECT_NAME,
        DocsFixtures.NOTE_TITLE,
        DocsFixtures.OCCURRED_AT,
        DocsFixtures.OCCURRED_AT,
        MeetingStatus.ENDED,
        DocsFixtures.OCCURRED_AT,
        DocsFixtures.OCCURRED_AT,
        6_500,
        null,
        NoteUserInfo(
            userId = DocsFixtures.MEMBER_ID,
            name = DocsFixtures.MEMBER_NAME,
            email = DocsFixtures.MEMBER_EMAIL,
            image = NoteDocumentation.PARTICIPANT_IMAGE,
        ),
        listOf(
            NoteParticipantInfo(
                participantId = DocsFixtures.PARTICIPANT_ID,
                userId = DocsFixtures.MEMBER_ID,
                guestId = null,
                name = DocsFixtures.MEMBER_NAME,
                email = DocsFixtures.MEMBER_EMAIL,
                image = NoteDocumentation.PARTICIPANT_IMAGE,
            ),
        ),
        contextTopic = "분기 로드맵 점검",
        contextBackground = "3분기 출시 일정과 담당자를 정한다.",
    )

    private fun performEndMeeting(): ResultActions = mockMvc.perform(
        post("/v1/notes/{noteId}/meeting-end", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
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

    private fun analysisResultResponseFields(prefix: String) = listOf(
        tsidField("$prefix.analysisId", "분석 잡의 13자리 TSID", DocsFixtures.ANALYSIS_ID),
        fieldWithPath("$prefix.analysisRunning")
            .description(
                "지금 분석이 돌고 있나. **성공본이 있으면 `retry` 쪽, 첫 분석이면 이 응답 자신의 `status`** 라 " +
                    "화면이 매번 둘을 가르면 한쪽을 빠뜨린다",
            )
            .docsField(JsonFieldType.BOOLEAN, example = false),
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

    private data class ErrorCase(val exception: RuntimeException, val status: Int, val code: String, val suffix: String)

    companion object {
        private const val FLOW_DESCRIPTION =
            "노트의 회의 뒤 분석 흐름 상태를 조회한다. 워크스페이스 멤버가 읽고, 저장된 사실에서 조회 때 계산한다. " +
                "retryable 은 지금 다시 요청하면 받아들여지는지이고 다시 요청 API 와 같은 판정이다."
        private const val REQUEST_DESCRIPTION =
            "**워크스페이스 멤버 누구나** 노트의 회의 분석을 다시 요청한다. 흐름 조회의 retryable 이 true 일 때만 받고 " +
                "아니면 409 이다(분석 입력 준비 전 포함). 결과는 콜백으로 온다. 응답에 **요청 뒤의 흐름 상태**가 실린다."
        private const val END_MEETING_DESCRIPTION =
            "**워크스페이스 멤버 누구나** 노트의 회의를 종료한다. PAUSED 회의도 이 API로 종료하며 별도 pause/resume HTTP API는 없다. " +
                "**응답이 갱신된 노트다** - 없는 동안 화면이 종료 시각을 브라우저의 Date.now() 로 지어냈다. " +
                "**녹음 중(IN_PROGRESS)이면 409 MEETING_RECORDING 이다** - 녹음자가 중지하거나 연결이 끊겨 PAUSED 가 된 뒤 종료한다. " +
                "시작만 하고 연결하지 못해 만료된 세션만 남은 회의는 종료하고 그 세션을 닫는다."
    }
}
