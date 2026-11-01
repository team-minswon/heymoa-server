package com.heymoa.agentchat.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import com.heymoa.analysis.application.AddMeetingReviewItemHandler
import com.heymoa.analysis.application.AddMeetingReviewItemService
import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.BatchPatchMeetingReviewItemsService
import com.heymoa.analysis.application.GetMeetingAnalysisFlowService
import com.heymoa.analysis.application.GetMeetingReviewService
import com.heymoa.analysis.application.GetMeetingReviewSummaryService
import com.heymoa.analysis.application.GetNoteTidyStatusService
import com.heymoa.analysis.application.MeetingReviewSuggestionHandler
import com.heymoa.analysis.application.PatchMeetingReviewItemHandler
import com.heymoa.analysis.application.ReplacementTargetHandler
import com.heymoa.analysis.application.UpdateMeetingReviewItemService
import com.heymoa.analysis.application.dto.AddMeetingReviewItemCommand
import com.heymoa.analysis.application.dto.AssigneeChange
import com.heymoa.analysis.application.dto.DecisionChange
import com.heymoa.analysis.application.dto.DueChange
import com.heymoa.analysis.application.dto.KnowledgeNodeOrigin
import com.heymoa.analysis.application.dto.MeetingAnalysisFlowResult
import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingAssigneeReference
import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.dto.MeetingReviewSuggestions
import com.heymoa.analysis.application.dto.MeetingReviewSummary
import com.heymoa.analysis.application.dto.NoteTidyStatus
import com.heymoa.analysis.application.dto.PatchMeetingReviewItemCommand
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import com.heymoa.analysis.application.exception.MeetingNotEndedException
import com.heymoa.analysis.application.exception.MeetingReviewConfirmedException
import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewSummaryStatus
import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.analysis.domain.ReviewDecision
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.analysis.presentation.api.MeetingReviewDocumentation
import com.heymoa.analysis.presentation.api.MeetingReviewSummaryDocumentation
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.shared.application.FieldPatch
import com.heymoa.shared.application.Patched
import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.docs.AGENT_TOKEN
import com.heymoa.support.docs.AGENT_TOKEN_HEADER
import com.heymoa.support.docs.ASSIGNEE_IMAGE
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.agentBatchPatchFields
import com.heymoa.support.docs.agentReadQueryParameters
import com.heymoa.support.docs.agentReadResource
import com.heymoa.support.docs.agentWriteFields
import com.heymoa.support.docs.agentWriteQueryParameters
import com.heymoa.support.docs.agentWriteResource
import com.heymoa.support.docs.assigneeFields
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.dueField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.request
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.snippet.Snippet
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate

class InternalAnalysisAgentControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var getReview: GetMeetingReviewService

    @Autowired private lateinit var getSummary: GetMeetingReviewSummaryService

    @Autowired private lateinit var getFlow: GetMeetingAnalysisFlowService

    @Autowired private lateinit var getTidyStatus: GetNoteTidyStatusService

    @Autowired private lateinit var assignees: AssigneeHandler

    @Autowired private lateinit var suggestions: MeetingReviewSuggestionHandler

    @Autowired private lateinit var replacementTargets: ReplacementTargetHandler

    @Autowired private lateinit var addItem: AddMeetingReviewItemHandler

    @Autowired private lateinit var patchItem: PatchMeetingReviewItemHandler

    @Autowired private lateinit var patchItems: BatchPatchMeetingReviewItemsService

    private val note = DocsFixtures.NOTE_ID
    private val user = DocsFixtures.MEMBER_ID
    private val base = "/internal/v1/notes/{noteId}"
    private val due = LocalDate.parse("2026-09-18")
    private val item = DocsFixtures.MEETING_ITEM_ID
    private val addDescription =
        "끝난 회의의 검토본에 항목을 더한다. 공개 경로와 달리 읽은 검토 판을 받지 않고, 검토를 잠근 시점의 판으로 더하므로 " +
            "승인 뒤 사람이 검토를 고쳤어도 충돌하지 않는다. 응답의 `target` 은 새 항목이다. 확정된 검토·끝나지 않은 회의는 " +
            "공개 경로와 같은 코드로 거절한다."
    private val updateDescription =
        "검토 항목의 바꾼 필드만 덮어쓴다. 판 대신 승인 카드에 보인 바뀌기 전 값(`before`)을 필드마다 받는다. 검토를 잠근 뒤 " +
            "최신 항목에 보낸 필드만 얹어 그 시점의 판으로 저장하므로, 그사이 사람이 고친 다른 필드는 남는다. 같은 필드를 사람도 " +
            "고쳤으면 에이전트 값으로 덮고 그 필드 이름을 `overwritten` 에 싣는다. 분석 제안의 선택은 받지 않는다. " +
            "확정된 검토·끝나지 않은 회의는 공개 경로와 같은 코드로 거절한다."
    private val addBody = """{"kind":"ACTION_ITEM","content":"검토한 업무",
        "assignee":{"type":"USER","id":"${DocsFixtures.MEMBER_ID}"},"due":"2026-09-18",
        "citations":[{"segmentId":"${DocsFixtures.SEGMENT_ID}","role":"SUPPORTS"}],"topicOrdinal":1}"""
    private val patchBody = """{"content":{"value":"검토한 업무","before":"업무"},
        "included":{"value":true,"before":false},
        "assignee":{"value":{"type":"USER","id":"${DocsFixtures.MEMBER_ID}"},"before":{"type":"SPEAKER_LABEL","label":"A"}},
        "due":{"value":"2026-09-18","before":null}}"""
    private val batchDescription =
        "한 노트의 검토 항목 여럿을 한 트랜잭션에서 바꾼 필드만 덮어쓴다. 항목마다 단건 검토 항목 수정과 같은 모양으로 바꾼 " +
            "필드와 승인 카드에 보인 바뀌기 전 값을 받는다. 검토를 한 번 잠그고 항목마다 최신 값 위에 얹으며, 한 항목이라도 " +
            "거절되면 아무 항목도 바뀌지 않는다. `target` 은 검토, `items` 는 항목마다 덮은 필드다. 항목 수는 설정한 상한" +
            "(기본 50)을 넘으면 400 이다."
    private val batchBody = """{"items":[{"itemId":"$item","changes":{"content":{"value":"검토한 업무","before":"업무"}}}]}"""
    private val snapshot = MeetingReviewSnapshot(
        DocsFixtures.ANALYSIS_ID,
        2,
        listOf(
            MeetingReviewItem(
                DocsFixtures.MEETING_ITEM_ID, 1, ProposalKind.ACTION_ITEM, "검토한 업무", true,
                listOf(ReviewCitation(DocsFixtures.SEGMENT_ID, CitationRole.SUPPORTS)),
                ReviewOriginalProposalRef(
                    DocsFixtures.SESSION_ID,
                    1,
                ),
                null, false, Assignee.user(DocsFixtures.MEMBER_ID), due,
                listOf(ReviewDecision(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID, MeetingSuggestionDecision.KEEP)),
            ),
        ),
    )

    @BeforeEach
    fun resolveAssignees() {
        val reference = MeetingAnalysisReference(DocsFixtures.SESSION_ID, 1)
        every { suggestions.suggestions(any(), any()) } returns mapOf(
            DocsFixtures.MEETING_ITEM_ID to MeetingReviewSuggestions(
                listOf(
                    MeetingRelationsResult.ProjectRelation(
                        reference,
                        KnowledgeReference(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID, 1),
                        "REPLACES",
                        "대체",
                        1,
                        MeetingRelationJudgment.PROPOSED,
                        true,
                        "이번 회의에서 결정을 바꿨습니다",
                        null,
                        listOf(DocsFixtures.SEGMENT_ID),
                    ),
                ),
                listOf(
                    MeetingRelationsResult.TaskChange(
                        reference,
                        KnowledgeReference(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID, 2),
                        KnowledgeTaskStatus.COMPLETED,
                        MeetingRelationsResult.Value(
                            MeetingAssigneeReference.Participant(Assignee.user(DocsFixtures.MEMBER_ID)),
                        ),
                        MeetingRelationsResult.Value(due),
                        "회의에서 끝났다고 말했습니다",
                        listOf(DocsFixtures.SEGMENT_ID),
                    ),
                ),
                MeetingItemEnrichmentResult.Assignment(
                    reference,
                    MeetingAssigneeReference.Participant(Assignee.user(DocsFixtures.MEMBER_ID)),
                    due,
                    listOf(DocsFixtures.SEGMENT_ID),
                ),
            ),
        )
        every { replacementTargets.targets(any(), any()) } returns mapOf(
            DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID to KnowledgeNodeOrigin(
                DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID,
                1,
                ProposalKind.DECISION,
                "배포는 금요일에 한다",
                DocsFixtures.NOTE_ID,
                "지난 주간 회의",
                Instant.parse("2026-09-10T01:00:00Z"),
                null,
                ReviewOriginalProposalRef(DocsFixtures.SESSION_ID, 1),
            ),
        )
        every { replacementTargets.taskOrigins(any(), any()) } returns mapOf(
            DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID to ReviewOriginalProposalRef(DocsFixtures.SESSION_ID, 2),
        )
        every { assignees.resolveOnNote(any(), any()) } returns mapOf(
            Assignee.user(DocsFixtures.MEMBER_ID) to
                ResolvedAssignee.Person(AssigneeType.USER, DocsFixtures.MEMBER_ID, "민수", ASSIGNEE_IMAGE),
        )
    }

    @Test
    fun `에이전트가 노트 정리 상태를 읽는다`() {
        every { getTidyStatus(user, note) } returns NoteTidyStatus(
            2,
            hasReview = true,
            confirmed = false,
            3,
            listOf(NoteTidyStatus.IncompleteItem(DocsFixtures.MEETING_ITEM_ID, "검토한 업무", true, false)),
        )

        performRead("$base/tidy-status")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.unnamedSpeakerCount").value(2))
            .andDo(
                document(
                    identifier = "getAgentNoteTidyStatus_Success",
                    resourceDetails = agentReadResource(
                        "에이전트용 노트 정리 상태 조회",
                        "이름 없는 화자 수, 담당·기한이 빈 검토 항목, 확정 전 남은 포함 항목 수를 한 번에 조회한다. " +
                            "검토본이 없으면 hasReview 가 false 이고 검토 쪽 값은 0·빈 목록이다.",
                        "NoteTidyStatusResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentReadQueryParameters(),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.noteId", "노트 식별자", note),
                                fieldWithPath("data.unnamedSpeakerCount").description("참여자로 풀리지 않은 화자 라벨 수")
                                    .docsField(JsonFieldType.NUMBER),
                                fieldWithPath("data.hasReview").description("검토본이 있는가")
                                    .docsField(JsonFieldType.BOOLEAN),
                                fieldWithPath("data.confirmed").description("검토본이 확정됐는가")
                                    .docsField(JsonFieldType.BOOLEAN),
                                fieldWithPath("data.remainingItemCount").description("확정 전 포함 항목 수")
                                    .docsField(JsonFieldType.NUMBER),
                                fieldWithPath("data.incompleteItems").description("담당이나 기한이 빈 포함 항목")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.incompleteItems[].itemId", "검토 항목 식별자", DocsFixtures.MEETING_ITEM_ID),
                                fieldWithPath("data.incompleteItems[].content").description("항목 내용")
                                    .docsField(JsonFieldType.STRING),
                                fieldWithPath("data.incompleteItems[].missingAssignee").description("담당이 비었는가")
                                    .docsField(JsonFieldType.BOOLEAN),
                                fieldWithPath("data.incompleteItems[].missingDue").description("기한이 비었는가")
                                    .docsField(JsonFieldType.BOOLEAN),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 저장된 검토본을 읽는다`() {
        every { getReview(user, note) } returns snapshot

        performRead("$base/meeting-review")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.reviewVersion").value(2))
            .andDo(
                document(
                    identifier = "getAgentMeetingReview_Success",
                    resourceDetails = agentReadResource(
                        "에이전트용 회의 검토본 조회",
                        "종료된 회의의 저장된 검토본을 조회한다.",
                        "MeetingReviewResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentReadQueryParameters(),
                        responseFields(MeetingReviewDocumentation.response()),
                    ),
                ),
            )
        verify(exactly = 1) { getReview(user, note) }
    }

    @Test
    fun `검토본이 아직 없으면 찾을 수 없다`() {
        every { getReview(user, note) } throws MeetingReviewNotFoundException()

        performRead("$base/meeting-review")
            .andExpect(status().isNotFound)
            .andDo(
                document(
                    identifier = "getAgentMeetingReview_MeetingReviewNotFoundException",
                    resourceDetails = agentReadResource(
                        "에이전트용 회의 검토본 조회",
                        "종료된 회의의 저장된 검토본을 조회한다.",
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentReadQueryParameters(),
                        responseFields(AppResponseDocumentation.errorResponseFields()),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 회의 요약을 읽는다`() {
        every { getSummary(user, note) } returns summary()

        performRead("$base/meeting-review/summary")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
            .andExpect(jsonPath("$.data.agendas[0].memberships[0].secondary").value(false))
            .andExpect(jsonPath("$.data.agendas[0].memberships[1].secondary").value(true))
            .andExpect(jsonPath("$.data.agendas[0].memberships[1].itemId").value(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID))
            .andExpect(jsonPath("$.data.agendas[0].sentences[0].text").value("목요일에 배포하기로 했습니다"))
            .andDo(
                document(
                    identifier = "getAgentMeetingReviewSummary_Success",
                    resourceDetails = agentReadResource(
                        "에이전트용 회의 요약 조회",
                        "노트의 최신 분석 요청이 받은 SUMMARY 결과를 화면 어휘로 다시 조립한다. 분석 전이어도 200 이고 status 로 가른다.",
                        "MeetingReviewSummaryResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentReadQueryParameters(),
                        responseFields(MeetingReviewSummaryDocumentation.response()),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 회의 뒤 분석 흐름을 읽는다`() {
        every { getFlow(user, note) } returns MeetingAnalysisFlowResult(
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

        performRead("$base/analyses/flow")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("REVIEWABLE"))
            .andExpect(jsonPath("$.data.retryable").value(false))
            .andDo(
                document(
                    identifier = "getAgentAnalysisFlow_Success",
                    resourceDetails = agentReadResource(
                        "에이전트용 회의 뒤 분석 흐름 조회",
                        "노트의 회의 뒤 분석 흐름 상태를 조회한다. 저장된 사실에서 조회 때 계산한다.",
                        "MeetingAnalysisFlowResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentReadQueryParameters(),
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
    fun `에이전트가 승인받은 검토 항목을 더한다`() {
        val command = AddMeetingReviewItemCommand(
            user,
            note,
            ProposalKind.ACTION_ITEM,
            "검토한 업무",
            listOf(ReviewCitation(DocsFixtures.SEGMENT_ID, CitationRole.SUPPORTS)),
            Assignee.user(DocsFixtures.MEMBER_ID),
            due,
            1,
        )
        every { addItem(command) } returns AddMeetingReviewItemHandler.Added(snapshot, item)

        performWrite(post("$base/meeting-review/items", note), addBody)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.target.kind").value("REVIEW_ITEM"))
            .andExpect(jsonPath("$.data.target.id").value(item))
            .andDo(
                document(
                    identifier = "createAgentMeetingReviewItem_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 검토 항목 추가",
                        addDescription,
                        "AgentWriteMeetingReviewResponse",
                        "AgentAddMeetingReviewItemRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentWriteQueryParameters(),
                        requestFields(
                            MeetingReviewDocumentation.add().filterNot {
                                it.path == "expectedReviewVersion"
                            },
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *MeetingReviewDocumentation.fields("data.data").toTypedArray(),
                                *agentWriteFields(AgentWriteTargetKind.REVIEW_ITEM, item).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `끝나지 않은 회의의 검토에는 에이전트가 항목을 더하지 못한다`() {
        every { addItem(any()) } throws MeetingNotEndedException()

        performWrite(post("$base/meeting-review/items", note), addBody)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("MEETING_NOT_ENDED"))
            .andDo(
                writeErrorDocument(
                    "createAgentMeetingReviewItem_MeetingNotEndedException",
                    "에이전트용 검토 항목 추가",
                    addDescription,
                    "AgentAddMeetingReviewItemRequest",
                    itemPath = false,
                ),
            )
    }

    @Test
    fun `에이전트가 바꾼 검토 항목은 바꾼 필드만 덮고 덮은 필드를 알린다`() {
        val command = PatchMeetingReviewItemCommand(
            user,
            note,
            item,
            FieldPatch("content", "검토한 업무", "업무"),
            FieldPatch("included", true, false),
            FieldPatch("assignee", Assignee.user(DocsFixtures.MEMBER_ID), Assignee.speaker(note, "A")),
            FieldPatch("due", due, null),
        )
        every { patchItem(command) } returns Patched(snapshot, listOf("content"))

        performWrite(patch("$base/meeting-review/items/{itemId}", note, item), patchBody)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.target.kind").value("REVIEW_ITEM"))
            .andExpect(jsonPath("$.data.overwritten[0]").value("content"))
            .andDo(
                document(
                    identifier = "updateAgentMeetingReviewItem_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 검토 항목 수정",
                        updateDescription,
                        "AgentPatchMeetingReviewResponse",
                        "PatchMeetingReviewItemRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter(), itemParameter()),
                        agentWriteQueryParameters(),
                        requestFields(patchRequestFields()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *MeetingReviewDocumentation.fields("data.data").toTypedArray(),
                                *agentWriteFields(AgentWriteTargetKind.REVIEW_ITEM, item, patch = true).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `확정된 검토의 항목은 에이전트가 바꾸지 못한다`() {
        every { patchItem(any()) } throws MeetingReviewConfirmedException()

        performWrite(patch("$base/meeting-review/items/{itemId}", note, item), patchBody)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("MEETING_REVIEW_CONFIRMED"))
            .andDo(
                writeErrorDocument(
                    "updateAgentMeetingReviewItem_MeetingReviewConfirmedException",
                    "에이전트용 검토 항목 수정",
                    updateDescription,
                    "PatchMeetingReviewItemRequest",
                ),
            )
    }

    @Test
    fun `끝나지 않은 회의의 검토 항목은 에이전트가 바꾸지 못한다`() {
        every { patchItem(any()) } throws MeetingNotEndedException()

        performWrite(patch("$base/meeting-review/items/{itemId}", note, item), patchBody)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("MEETING_NOT_ENDED"))
            .andDo(
                writeErrorDocument(
                    "updateAgentMeetingReviewItem_MeetingNotEndedException",
                    "에이전트용 검토 항목 수정",
                    updateDescription,
                    "PatchMeetingReviewItemRequest",
                ),
            )
    }

    @Test
    fun `에이전트가 한 노트의 검토 항목 여럿을 한 번에 바꾸고 항목마다 덮은 필드를 알린다`() {
        val command = PatchMeetingReviewItemCommand(user, note, item, FieldPatch("content", "검토한 업무", "업무"))
        every { patchItems(user, note, listOf(command)) } returns listOf(Patched(snapshot, listOf("content")))

        performWrite(patch("$base/meeting-review/items/batch", note), batchBody)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.target.kind").value("MEETING_REVIEW"))
            .andExpect(jsonPath("$.data.items[0].target.id").value(item))
            .andExpect(jsonPath("$.data.items[0].overwritten[0]").value("content"))
            .andDo(
                document(
                    identifier = "updateAgentMeetingReviewItems_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 검토 항목 일괄 수정",
                        batchDescription,
                        "AgentBatchPatchMeetingReviewResponse",
                        "AgentPatchMeetingReviewItemsRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentWriteQueryParameters(),
                        requestFields(batchRequestFields()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *MeetingReviewDocumentation.fields("data.data").toTypedArray(),
                                *agentBatchPatchFields(
                                    AgentWriteTargetKind.MEETING_REVIEW,
                                    note,
                                    AgentWriteTargetKind.REVIEW_ITEM,
                                    item,
                                ).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `검토 항목 하나라도 없으면 에이전트의 일괄 수정은 아무것도 바꾸지 못한다`() {
        every { patchItems(any(), any(), any()) } throws MeetingReviewNotFoundException()

        performWrite(patch("$base/meeting-review/items/batch", note), batchBody)
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("MEETING_REVIEW_NOT_FOUND"))
            .andDo(
                writeErrorDocument(
                    "updateAgentMeetingReviewItems_MeetingReviewNotFoundException",
                    "에이전트용 검토 항목 일괄 수정",
                    batchDescription,
                    "AgentPatchMeetingReviewItemsRequest",
                    itemPath = false,
                ),
            )
    }

    @Test
    fun `에이전트가 항목 없이 일괄 수정을 보내면 서비스를 부르지 않고 잘못된 요청이다`() {
        performWrite(patch("$base/meeting-review/items/batch", note), """{"items":[]}""")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.details[0].field").value("items"))
            .andDo(
                writeErrorDocument(
                    "updateAgentMeetingReviewItems_BadRequest",
                    "에이전트용 검토 항목 일괄 수정",
                    batchDescription,
                    "AgentPatchMeetingReviewItemsRequest",
                    itemPath = false,
                ),
            )

        verify(exactly = 0) { patchItems(any(), any(), any()) }
    }

    @Test
    fun `읽기 쿼리 파라미터가 빠지면 서비스를 부르지 않고 잘못된 요청이다`() {
        mockMvc.perform(
            get("$base/analyses/flow", note)
                .header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
                .param("requestedBy", user),
        ).andExpect(status().isBadRequest)

        verify(exactly = 0) { getFlow(any(), any()) }
    }

    private fun performWrite(builder: MockHttpServletRequestBuilder, body: String): ResultActions = mockMvc.perform(
        builder.header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
            .queryParam("approvalId", DocsFixtures.AGENT_APPROVAL_ID)
            .queryParam("requestedBy", user)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun writeErrorDocument(
        identifier: String,
        summary: String,
        description: String,
        requestSchema: String,
        itemPath: Boolean = true,
    ) = document(
        identifier = identifier,
        resourceDetails = agentWriteResource(summary, description, "AppErrorResponse", requestSchema),
        snippets = arrayOf(
            if (itemPath) pathParameters(noteParameter(), itemParameter()) else pathParameters(noteParameter()),
            agentWriteQueryParameters(),
            responseFields(AppResponseDocumentation.errorResponseFields()),
        ),
    )

    private fun itemParameter() = tsidParameter("itemId", "검토 항목 식별자", item)

    private fun patchRequestFields(prefix: String = ""): List<FieldDescriptor> = listOf(
        changeField("${prefix}content", "내용"),
        fieldWithPath("${prefix}content.value").description("바꿀 내용. 빈 내용은 거절한다")
            .docsField(JsonFieldType.STRING, optional = true, contractRequired = true, minLength = 1),
        fieldWithPath("${prefix}content.before").description("승인 카드에 보인 바뀌기 전 내용")
            .docsField(JsonFieldType.STRING, optional = true, contractRequired = true),
        changeField("${prefix}included", "포함 여부"),
        fieldWithPath("${prefix}included.value").description("바꿀 포함 여부")
            .docsField(JsonFieldType.BOOLEAN, optional = true, contractRequired = true),
        fieldWithPath("${prefix}included.before").description("승인 카드에 보인 바뀌기 전 포함 여부")
            .docsField(JsonFieldType.BOOLEAN, optional = true, contractRequired = true),
        changeField("${prefix}assignee", "담당. 할 일·이슈·질문만 받는다. `value: null` 이면 해제한다"),
        *assigneeFields(
            "${prefix}assignee.value",
            "바꿀 담당. 사람은 {type: USER|GUEST, id}, 회의 라벨은 {type: SPEAKER_LABEL, label}. 해제면 null",
            keys = listOf("id", "label"),
        ),
        *assigneeFields(
            "${prefix}assignee.before",
            "승인 카드에 보인 바뀌기 전 담당. 사람으로 풀린 회의 라벨은 그 사람이다. 없었으면 null",
            keys = listOf("id", "label"),
        ),
        changeField("${prefix}due", "기한. 할 일·이슈·질문만 받는다. `value: null` 이면 지운다"),
        dueField("${prefix}due.value", "바꿀 기한. 지우면 null"),
        dueField("${prefix}due.before", "승인 카드에 보인 바뀌기 전 기한. 없었으면 null"),
    )

    private fun batchRequestFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("items").description("바꿀 항목들. 1개 이상, 설정한 상한(기본 50) 이하")
            .docsField(JsonFieldType.ARRAY),
        tsidField("items[].itemId", "바꿀 검토 항목의 13자리 TSID", item),
        fieldWithPath("items[].changes")
            .description("그 항목에서 바꾼 필드. 단건 검토 항목 수정과 같은 모양이다")
            .docsField(JsonFieldType.OBJECT),
        *patchRequestFields("items[].changes.").toTypedArray(),
    )

    private fun changeField(path: String, description: String): FieldDescriptor = fieldWithPath(path)
        .description("$description. 바꾸지 않으면 뺀다. 넣으면 `value` 와 `before` 를 둘 다 싣는다")
        .docsField(JsonFieldType.OBJECT, optional = true)

    private fun performRead(template: String): ResultActions = mockMvc.perform(
        get(template, note)
            .header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
            .param("requestedBy", user)
            .param("turnId", DocsFixtures.AGENT_TURN_ID)
            .accept(MediaType.APPLICATION_JSON),
    )

    private fun noteParameter() = tsidParameter("noteId", "회의 식별자", note)

    private fun summary(): MeetingReviewSummary {
        val item = DocsFixtures.MEETING_ITEM_ID
        return MeetingReviewSummary(
            MeetingReviewSummaryStatus.SUCCEEDED,
            DocsFixtures.ANALYSIS_ID,
            MeetingReviewSummary.Headline("배포 일정을 목요일로 정했습니다", listOf(1)),
            listOf(MeetingReviewSummary.LeadSentence("배포 준비와 남은 이슈를 정리했습니다", listOf(1))),
            listOf(
                MeetingReviewSummary.Topic(
                    1,
                    "배포 일정",
                    item,
                    item,
                    listOf(MeetingReviewSummary.Member(item, ProposalKind.DECISION)),
                    listOf(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID),
                    listOf(MeetingReviewSummary.Relation(item, item, "RESOLVES", "해결")),
                    listOf(MeetingReviewSummary.Sentence("목요일에 배포하기로 했습니다", listOf(item))),
                    listOf(item),
                ),
            ),
        )
    }
}
