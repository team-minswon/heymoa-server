package com.heymoa.analysis.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.analysis.application.AddMeetingReviewItemService
import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.GetMeetingReviewService
import com.heymoa.analysis.application.GetMeetingReviewSummaryService
import com.heymoa.analysis.application.MeetingReviewSuggestionHandler
import com.heymoa.analysis.application.ReplacementTargetHandler
import com.heymoa.analysis.application.UpdateMeetingReviewItemService
import com.heymoa.analysis.application.dto.AssigneeChange
import com.heymoa.analysis.application.dto.DecisionChange
import com.heymoa.analysis.application.dto.DueChange
import com.heymoa.analysis.application.dto.KnowledgeNodeOrigin
import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingAssigneeReference
import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.dto.MeetingReviewSuggestions
import com.heymoa.analysis.application.dto.MeetingReviewSummary
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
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
import com.heymoa.analysis.domain.ReviewTaskChange
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.docs.ASSIGNEE_IMAGE
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.request
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.snippet.Snippet
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate

@WithMockMember
class MeetingReviewControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var get: GetMeetingReviewService

    @Autowired private lateinit var add: AddMeetingReviewItemService

    @Autowired private lateinit var update: UpdateMeetingReviewItemService

    @Autowired private lateinit var assignees: AssigneeHandler

    @Autowired private lateinit var suggestions: MeetingReviewSuggestionHandler

    @Autowired private lateinit var getSummary: GetMeetingReviewSummaryService

    @Autowired private lateinit var replacementTargets: ReplacementTargetHandler

    private val due = LocalDate.parse("2026-09-18")
    private val draft = ReviewTaskChange(
        2,
        KnowledgeTaskStatus.COMPLETED,
        ReviewTaskChange.AssigneeValue(Assignee.user(DocsFixtures.MEMBER_ID)),
        ReviewTaskChange.DueValue(null),
    )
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
                listOf(
                    ReviewDecision(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID, MeetingSuggestionDecision.KEEP, draft),
                    ReviewDecision("0K9GVJT2C4Q22", MeetingSuggestionDecision.END),
                    ReviewDecision("0K9GVJT2C4Q23", MeetingSuggestionDecision.APPLIED),
                ),
            ),
        ),
    )
    private val addBody = """{"expectedReviewVersion":1,"kind":"ACTION_ITEM","content":"검토한 업무",
        "assignee":{"type":"USER","id":"${DocsFixtures.MEMBER_ID}"},"due":"2026-09-18",
        "citations":[{"segmentId":"${DocsFixtures.SEGMENT_ID}","role":"SUPPORTS"}],"topicOrdinal":1}"""
    private val updateBody = """{"expectedReviewVersion":1,"expectedItemRevision":1,"content":"검토한 업무",
        "included":true,"projectSelected":true,"assignee":null,"due":"2026-09-18",
        "decisions":[{"targetId":"${DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID}","decision":"APPLY",
        "taskChange":{"expectedRevision":2,"status":"COMPLETED",
        "assignee":{"value":{"type":"USER","id":"${DocsFixtures.MEMBER_ID}"}},"due":{"value":null}}}]}"""
    private val command = UpdateMeetingReviewItemCommand(
        1,
        1,
        "검토한 업무",
        true,
        AssigneeChange(null),
        DueChange(due),
        listOf(DecisionChange(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID, MeetingSuggestionDecision.APPLY, draft)),
        projectSelected = true,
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

    @Test fun `멤버의 저장 검토본 조회를 문서화합니다`() {
        every { get(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns snapshot
        perform("getMeetingReview", HttpMethod.GET, expected = 200)
        every { suggestions.suggestions(any(), any()) } returns emptyMap()
        mockMvc.perform(request(HttpMethod.GET, "/v1/notes/{noteId}/meeting-review", DocsFixtures.NOTE_ID))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].replacements").isEmpty)
            .andExpect(jsonPath("$.data.items[0].taskChanges").isEmpty)
            .andExpect(jsonPath("$.data.items[0].decisions[1].targetId").value("0K9GVJT2C4Q22"))
            .andExpect(jsonPath("$.data.items[0].decisions[1].decision").value("END"))
            .andExpect(jsonPath("$.data.items[0].decisions[2].decision").value("APPLIED"))
        verify(exactly = 2) { get(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) }
    }

    @Test fun `사람 추가 요청과 새 검토본 버전을 문서화합니다`() {
        every {
            add(
                DocsFixtures.MEMBER_ID,
                DocsFixtures.NOTE_ID,
                1,
                ProposalKind.ACTION_ITEM,
                "검토한 업무",
                listOf(ReviewCitation(DocsFixtures.SEGMENT_ID, CitationRole.SUPPORTS)),
                Assignee.user(DocsFixtures.MEMBER_ID),
                due,
                1,
            )
        } returns snapshot
        perform("createMeetingReviewItem", HttpMethod.POST, "/items", addBody, 201)
        verify(exactly = 1) {
            add(
                DocsFixtures.MEMBER_ID,
                DocsFixtures.NOTE_ID,
                1,
                ProposalKind.ACTION_ITEM,
                "검토한 업무",
                listOf(ReviewCitation(DocsFixtures.SEGMENT_ID, CitationRole.SUPPORTS)),
                Assignee.user(DocsFixtures.MEMBER_ID),
                due,
                1,
            )
        }
    }

    @Test fun `항목 편집의 생략과 명시 해제를 문서화합니다`() {
        every {
            update(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID, DocsFixtures.MEETING_ITEM_ID, command)
        } returns snapshot
        perform("updateMeetingReviewItem", HttpMethod.PATCH, "/items/{itemId}", updateBody, 200)
        verify(exactly = 1) {
            update(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID, DocsFixtures.MEETING_ITEM_ID, command)
        }
    }

    @Test fun `업무 초안이 없거나 담당 모양과 기대 판이 잘못되면 서비스를 호출하지 않습니다`() {
        val invalid = listOf(
            """{"decision":"APPLY","targetId":"${DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID}"}""",
            """{"decision":"APPLY","targetId":"${DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID}","taskChange":{"expectedRevision":0}}""",
            """{"decision":"APPLY","targetId":"${DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID}","taskChange":{"expectedRevision":1,"assignee":{"value":{"type":"USER"}}}}""",
            """{"decision":"APPLY","targetId":"${DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID}","taskChange":{"expectedRevision":1,"due":{}}}""",
        )
        invalid.forEach { choice ->
            perform(
                "updateMeetingReviewItem",
                HttpMethod.PATCH,
                "/items/{itemId}",
                """{"expectedReviewVersion":1,"expectedItemRevision":1,"decisions":[$choice]}""",
                400,
                "BadRequest",
            )
        }
        verify(exactly = 0) { update(any(), any(), any(), any()) }
    }

    @Test fun `미생성 검토본은 찾을 수 없음으로 응답합니다`() {
        every { get(any(), any()) } throws MeetingReviewNotFoundException()
        perform("getMeetingReview", HttpMethod.GET, expected = 404, failure = "MeetingReviewNotFoundException")
    }

    @Test fun `추가의 오래된 검토본 버전은 충돌로 응답합니다`() {
        every { add(any(), any(), any(), any(), any(), any(), any(), any(), any()) } throws
            MeetingReviewConflictException()
        perform("createMeetingReviewItem", HttpMethod.POST, "/items", addBody, 409, "MeetingReviewConflictException")
    }

    @Test fun `편집의 오래된 항목 버전은 충돌로 응답합니다`() {
        every { update(any(), any(), any(), any()) } throws MeetingReviewConflictException()
        perform(
            "updateMeetingReviewItem",
            HttpMethod.PATCH,
            "/items/{itemId}",
            updateBody,
            409,
            "MeetingReviewConflictException",
        )
    }

    @Test fun `확정된 검토본의 추가는 충돌과 다른 코드로 응답합니다`() {
        every { add(any(), any(), any(), any(), any(), any(), any(), any(), any()) } throws
            MeetingReviewConfirmedException()
        perform("createMeetingReviewItem", HttpMethod.POST, "/items", addBody, 409, "MeetingReviewConfirmedException")
    }

    @Test fun `확정된 검토본의 편집은 충돌과 다른 코드로 응답합니다`() {
        every { update(any(), any(), any(), any()) } throws MeetingReviewConfirmedException()
        perform(
            "updateMeetingReviewItem",
            HttpMethod.PATCH,
            "/items/{itemId}",
            updateBody,
            409,
            "MeetingReviewConfirmedException",
        )
    }

    @Test fun `잘못된 추가 버전은 서비스를 호출하지 않습니다`() {
        perform(
            "createMeetingReviewItem",
            HttpMethod.POST,
            "/items",
            addBody.replace("\"expectedReviewVersion\":1", "\"expectedReviewVersion\":0"),
            400,
            "BadRequest",
        )
        verify(exactly = 0) { add(any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test fun `멤버의 회의 요약 조회를 문서화합니다`() {
        every { getSummary(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns summary()
        performSummary(200).andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
            .andExpect(jsonPath("$.data.agendas[0].memberships[0].secondary").value(false))
            .andExpect(jsonPath("$.data.agendas[0].memberships[1].secondary").value(true))
            .andExpect(jsonPath("$.data.agendas[0].memberships[1].itemId").value(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID))
            .andExpect(jsonPath("$.data.topics[0].members[0].itemId").value(DocsFixtures.MEETING_ITEM_ID))
            .andExpect(jsonPath("$.data.agendas[0].alsoItemIds[0]").value(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID))
        verify(exactly = 1) { getSummary(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) }
    }

    @Test fun `없는 노트의 요약은 찾을 수 없음으로 응답합니다`() {
        every { getSummary(any(), any()) } throws NoteNotFoundException()
        performSummary(404, "NoteNotFoundException").andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
    }

    @Test fun `멤버가 아닌 사용자의 요약 조회는 찾을 수 없음으로 응답합니다`() {
        every { getSummary(any(), any()) } throws WorkspaceNotFoundException()
        performSummary(404, "WorkspaceNotFoundException")
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
    }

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

    private fun performSummary(expected: Int, failure: String? = null) = mockMvc.perform(
        request(HttpMethod.GET, "/v1/notes/{noteId}/meeting-review/summary", DocsFixtures.NOTE_ID),
    ).andExpect(status().`is`(expected))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andDo(
            document(
                identifier = "getMeetingReviewSummary_${failure ?: "Success"}",
                resourceDetails = resourceDetails().tag("MeetingReview").summary("회의 요약 조회").description(
                    "노트의 최신 분석 요청이 받은 SUMMARY 결과를 화면 어휘로 다시 조립합니다. 명제 참조는 전부 검토 항목 ID 로 " +
                        "풀립니다. 노트 멤버가 읽습니다. 분석 전이거나 SUMMARY 가 없어도 200 이고 status 로 가릅니다.",
                ).responseSchema(
                    Schema(if (failure == null) "MeetingReviewSummaryResponse" else "AppErrorResponse"),
                ),
                snippets = arrayOf(
                    pathParameters(tsidParameter("noteId", "회의 식별자", DocsFixtures.NOTE_ID)),
                    responseFields(
                        if (failure == null) {
                            MeetingReviewSummaryDocumentation.response()
                        } else {
                            AppResponseDocumentation.errorResponseFields()
                        },
                    ),
                ),
            ),
        )

    private fun perform(
        operation: String,
        method: HttpMethod,
        suffix: String = "",
        body: String? = null,
        expected: Int,
        failure: String? = null,
    ) {
        val builder = request(
            method,
            "/v1/notes/{noteId}/meeting-review$suffix",
            DocsFixtures.NOTE_ID,
            DocsFixtures.MEETING_ITEM_ID,
        ).contentType(MediaType.APPLICATION_JSON)
        body?.let { builder.content(it) }
        val details = resourceDetails().tag("MeetingReview").summary(operation).description(
            "종료된 회의의 별도 검토본 저장·조회입니다. 검토본은 회의 분석 성공 콜백이 만듭니다. " +
                "추가·편집·조회는 노트 멤버에게 허용합니다. 선택과 업무 변경 초안의 저장은 실제 프로젝트 할 일을 바꾸지 않습니다. " +
                "버전 충돌 시 GET으로 다시 읽습니다. 준비·관계·승인 상태는 이 응답에 포함하지 않습니다.",
        ).responseSchema(Schema(if (failure == null) "MeetingReviewResponse" else "AppErrorResponse"))
        val snippets = mutableListOf<Snippet>(
            pathParameters(
                buildList {
                    add(tsidParameter("noteId", "회의 식별자", DocsFixtures.NOTE_ID))
                    if (suffix.contains("{itemId}")) {
                        add(tsidParameter("itemId", "검토 항목 ID", DocsFixtures.MEETING_ITEM_ID))
                    }
                },
            ),
        )
        if (body != null) {
            val editing = method == HttpMethod.PATCH
            val schemaName = if (editing) "UpdateMeetingReviewItemRequest" else "AddMeetingReviewItemRequest"
            details.requestSchema(Schema(schemaName))
            val fields = if (editing) MeetingReviewDocumentation.update() else MeetingReviewDocumentation.add()
            snippets.add(requestFields(fields))
        }
        snippets.add(
            responseFields(
                if (failure == null) {
                    MeetingReviewDocumentation.response()
                } else {
                    AppResponseDocumentation.errorResponseFields()
                },
            ),
        )
        val result = mockMvc.perform(builder).andExpect(status().`is`(expected))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        if (failure == null) {
            result.andExpect(jsonPath("$.data.reviewVersion").value(2))
                .andExpect(
                    jsonPath("$.data.items[0].decisions[0].targetId").value(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID),
                )
                .andExpect(jsonPath("$.data.items[0].decisions[0].decision").value("KEEP"))
                .andExpect(jsonPath("$.data.items[0].decisions[0].taskChange.expectedRevision").value(2))
                .andExpect(jsonPath("$.data.items[0].decisions[0].taskChange.due.value").isEmpty)
        }
        result.andDo(
            document(
                identifier = "${operation}_${failure ?: "Success"}",
                resourceDetails = details,
                snippets = snippets.toTypedArray(),
            ),
        )
    }
}
