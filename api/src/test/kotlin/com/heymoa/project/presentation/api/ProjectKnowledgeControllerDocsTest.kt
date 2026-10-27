package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.project.application.ExpandProjectKnowledgeRelationsService
import com.heymoa.project.application.GetMeetingRecordChangesService
import com.heymoa.project.application.GetProjectKnowledgeChangesService
import com.heymoa.project.application.GetProjectKnowledgeService
import com.heymoa.project.application.ListProjectKnowledgeService
import com.heymoa.project.application.ReadProjectConceptSummaryService
import com.heymoa.project.application.dto.MeetingRecordChange
import com.heymoa.project.application.dto.MeetingRecordChangesResult
import com.heymoa.project.application.dto.ProjectConceptSummaryResult
import com.heymoa.project.application.dto.ProjectKnowledgeChangesResult
import com.heymoa.project.application.dto.ProjectKnowledgeDetailQuery
import com.heymoa.project.application.dto.ProjectKnowledgeDetailResult
import com.heymoa.project.application.dto.ProjectKnowledgeEvidence
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeListQuery
import com.heymoa.project.application.dto.ProjectKnowledgeListResult
import com.heymoa.project.application.dto.ProjectKnowledgePage
import com.heymoa.project.application.dto.ProjectKnowledgeRelation
import com.heymoa.project.application.dto.ProjectKnowledgeRelationsQuery
import com.heymoa.project.application.dto.ProjectKnowledgeRelationsResult
import com.heymoa.project.application.dto.RelationDirection
import com.heymoa.project.application.dto.TraversedKnowledgeRelation
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.application.exception.ProjectKnowledgeTraversalInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.project.domain.ProjectConceptSummaryStatus
import com.heymoa.project.domain.ProjectSummaryContent
import com.heymoa.project.domain.ProjectSummaryGeneration
import com.heymoa.project.domain.ProjectSummarySuccess
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeChangeCursorCodec
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.docs.ASSIGNEE_IMAGE
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.assigneeFields
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.dueField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate

class ProjectKnowledgeControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var list: ListProjectKnowledgeService

    @Autowired private lateinit var detail: GetProjectKnowledgeService

    @Autowired private lateinit var expand: ExpandProjectKnowledgeRelationsService

    @Autowired private lateinit var summary: ReadProjectConceptSummaryService

    @Autowired private lateinit var changes: GetProjectKnowledgeChangesService

    @Autowired private lateinit var recordChanges: GetMeetingRecordChangesService

    private val project = DocsFixtures.PROJECT_ID
    private val workspace = DocsFixtures.WORKSPACE_ID
    private val user = DocsFixtures.MEMBER_ID
    private val itemId = DocsFixtures.MEETING_ITEM_ID
    private val base = "/internal/v1/projects/{projectId}/knowledge"
    private val item = ProjectKnowledgeItem(
        KnowledgeReference(itemId, 2),
        ProposalKind.ACTION_ITEM,
        "확정된 할 일",
        true,
        KnowledgeTaskStatus.OPEN,
        ResolvedAssignee.Person(AssigneeType.USER, DocsFixtures.MEMBER_ID, "민수", ASSIGNEE_IMAGE),
        LocalDate.parse("2026-09-18"),
        listOf(DocsFixtures.SEGMENT_ID),
    )

    /** 확장 예시의 반대쪽 끝점. **관계의 양 끝이 `items` 에 다 있어야 한다** — 소비자가 끝점이 빠진 응답을 거절한다. */
    private val endpointItem = ProjectKnowledgeItem(
        KnowledgeReference(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID, 1),
        ProposalKind.DECISION,
        "확정된 결정",
        true,
        null,
        null,
        null,
        listOf(DocsFixtures.SEGMENT_ID),
    )
    private val traversed = ProjectKnowledgeRelation(
        DocsFixtures.KNOWLEDGE_RELATION_ID,
        item.reference,
        KnowledgeReference(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID, 1),
        "NEW_KIND",
        "생성 당시 이름",
        4,
        "관계 이유",
        "관계 조건",
        true,
        listOf(DocsFixtures.SEGMENT_ID),
    )

    @Test
    fun `승인 지식 목록의 항목과 이어 읽기 계약을 생성합니다`() {
        every { list(user, workspace, project, ProjectKnowledgeListQuery()) } returns
            ProjectKnowledgeListResult(4, ProjectKnowledgePage(listOf(item), true, itemId))
        mockMvc.perform(
            get("$base/items", project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace).param("requestedBy", user),
        )
            .andExpect(status().isOk).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.items[0].reference.itemId").value(itemId))
            .andDo(
                document(
                    "listProjectKnowledge_Success",
                    resourceDetails = operationDetails("listProjectKnowledge")
                        .responseSchema(Schema("ProjectKnowledgeListResponse")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("projectId", "선택 프로젝트", project)),
                        queryParameters(
                            *scopeParameters(),
                            tsidParameter("afterItemId", "같은 승인 판의 마지막 항목", itemId).docsParameter(optional = true),
                            parameterWithName("limit")
                                .description("페이지 크기, 기본 50")
                                .docsParameter(
                                    optional = true,
                                    minimum = 1,
                                    maximum = 100,
                                    format = "int32",
                                    example = 50,
                                ),

                            parameterWithName("currentOnly")
                                .description("기본 true. false는 과거 항목도 포함합니다")
                                .docsParameter(
                                    optional = true,
                                    example = "true",
                                    enumValues = listOf("true", "false"),
                                ),
                            parameterWithName("kind")
                                .description(
                                    "이 종류만 냅니다. ACTION_ITEM은 할 일만, 그 밖은 그 종류의 노드만. " +
                                        "생략하면 전부. 커서·hasMore는 걸러진 목록 기준입니다",
                                )
                                .docsParameter(
                                    optional = true,
                                    example = "ACTION_ITEM",
                                    enumValues = ProposalKind.entries.map { it.name },
                                ),
                        ),

                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                number("data.approvalVersion", "이 페이지의 승인 기준 판", 0),
                                fieldWithPath("data.items")
                                    .description("승인 항목")
                                    .type(JsonFieldType.ARRAY),
                                *itemFields("data.items[]"),
                                *pageFields("data"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { list(user, workspace, project, ProjectKnowledgeListQuery()) }
    }

    @Test
    fun `상세 관계와 근거의 독립 페이지 및 원문을 생성합니다`() {
        val relation = ProjectKnowledgeRelation(
            DocsFixtures.ANALYSIS_ID, item.reference,
            KnowledgeReference(
                DocsFixtures.OTHER_MEMBER_ID,
                1,
            ),
            "NEW_KIND",
            "생성 당시 이름",
            3,
            "승인 이유",
            "승인 조건",
            true,
            item.evidence,
        )
        val evidence = ProjectKnowledgeEvidence(
            DocsFixtures.SEGMENT_ID,
            DocsFixtures.NOTE_ID,
            DocsFixtures.SEGMENT_ID,

            "전사 근거 원문",
            ProposalKey(DocsFixtures.PARTICIPANT_ID, 1),
        )
        every { detail(user, workspace, project, itemId, ProjectKnowledgeDetailQuery()) } returns
            ProjectKnowledgeDetailResult(
                4,
                item,
                ProjectKnowledgePage(
                    listOf(relation),
                    true,
                    relation.id,
                ),
                ProjectKnowledgePage(
                    listOf(evidence),
                    true,
                    evidence.id,
                ),
            )
        mockMvc.perform(
            get(
                "$base/items/{itemId}",
                project,
                itemId,
            ).header(
                "X-Internal-Token",
                "test-internal-token",
            )
                .param("workspaceId", workspace).param("requestedBy", user),
        )
            .andExpect(status().isOk).andExpect(jsonPath("$.data.relations.items[0].conditions").value("승인 조건"))
            .andDo(
                document(
                    "getProjectKnowledge_Success",
                    resourceDetails = operationDetails("getProjectKnowledge")
                        .responseSchema(Schema("ProjectKnowledgeDetailResponse")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter(
                                "projectId",
                                "선택 프로젝트",
                                project,
                            ),
                            tsidParameter(
                                "itemId",
                                "승인 항목",
                                itemId,
                            ),
                        ),

                        queryParameters(
                            *scopeParameters(),
                            tsidParameter(
                                "afterRelationId",
                                "관계 마지막 ID. approvalVersion 필요",
                                relation.id,
                            ).docsParameter(optional = true),

                            tsidParameter(
                                "afterEvidenceId",
                                "근거 마지막 ID. approvalVersion 필요",
                                evidence.id,
                            ).docsParameter(optional = true),

                            parameterWithName("relationLimit")
                                .description("관계 페이지 크기, 기본 50. 0은 생략하며 afterRelationId와 함께 쓰지 않습니다")
                                .docsParameter(
                                    optional = true,
                                    minimum = 0,
                                    maximum = 100,
                                    format = "int32",
                                    example = 50,
                                ),

                            parameterWithName("evidenceLimit")
                                .description("근거 페이지 크기, 기본 50. 0은 생략하며 afterEvidenceId와 함께 쓰지 않습니다")
                                .docsParameter(
                                    optional = true,
                                    minimum = 0,
                                    maximum = 100,
                                    format = "int32",
                                    example = 50,
                                ),
                        ),

                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                number("data.approvalVersion", "같은 읽기의 승인 판", 0),
                                fieldWithPath("data.item")
                                    .description("승인 항목")
                                    .type(JsonFieldType.OBJECT),
                                *itemFields("data.item"),

                                obj("data.relations", "관계 페이지. 생략 시 null", true),
                                fieldWithPath("data.relations.items")
                                    .description("직접 승인 관계")
                                    .type(JsonFieldType.ARRAY),
                                tsidField("data.relations.items[].id", "승인 관계 ID", relation.id),
                                *referenceFields("data.relations.items[].source"),
                                *referenceFields("data.relations.items[].target"),

                                string(
                                    "data.relations.items[].kind",
                                    "열린 관계 종류",
                                ),
                                string(
                                    "data.relations.items[].label",
                                    "생성 당시 표시 이름",
                                ),

                                number(
                                    "data.relations.items[].definitionVersion",
                                    "관계 정의 판",
                                    1,
                                ),
                                string(
                                    "data.relations.items[].reason",
                                    REASON_DESCRIPTION,
                                    true,
                                ),

                                string(
                                    "data.relations.items[].conditions",
                                    "승인 조건 원문",
                                    true,
                                ),
                                bool(
                                    "data.relations.items[].current",
                                    "현재 유효성",
                                ),

                                ids(
                                    "data.relations.items[].evidence",
                                    "관계 근거 ID. 회의 안 관계는 빈 목록 — 근거는 양 끝 항목의 근거를 본다",
                                ),
                                *pageFields("data.relations"),
                                obj("data.evidence", "근거 페이지. 생략 시 null", true),
                                fieldWithPath("data.evidence.items")
                                    .description("전체 직접 근거 중 이 페이지")
                                    .type(JsonFieldType.ARRAY),
                                tsidField("data.evidence.items[].id", "근거 발화 ID. segmentId 와 같습니다", evidence.id),
                                tsidField("data.evidence.items[].noteId", "원본 회의", evidence.noteId),
                                tsidField("data.evidence.items[].segmentId", "원본 전사", evidence.segmentId),
                                string(
                                    "data.evidence.items[].text",
                                    "원본 전사 본문",
                                ),
                                obj(
                                    "data.evidence.items[].originalProposalRef",
                                    "선택 원장 출처",
                                    true,
                                ),

                                tsidField(
                                    "data.evidence.items[].originalProposalRef.proposalId",
                                    "원장 명제",
                                    DocsFixtures.PARTICIPANT_ID,
                                ),

                                number(
                                    "data.evidence.items[].originalProposalRef.revision",
                                    "원장 출처 판",
                                    1,
                                ),
                                *pageFields("data.evidence"),

                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { detail(user, workspace, project, itemId, ProjectKnowledgeDetailQuery()) }
    }

    @Test
    fun `요약은 현재 기준과 마지막 성공의 생성 기준을 나눠 문서화합니다`() {
        val source = ProjectSummaryContent.Source(
            com.heymoa.project.domain.ProjectSummarySourceType.APPROVED,
            null,
            item.reference,
            item.evidence,
        )
        val description = ProjectSummaryContent.Source(
            com.heymoa.project.domain.ProjectSummarySourceType.DESCRIPTION,
            1,
            null,
            emptyList(),
        )
        val body = ProjectSummaryContent(
            listOf(
                ProjectSummaryContent.Statement(
                    com.heymoa.project.domain.ProjectSummarySection.PURPOSE_SCOPE,
                    "목적",
                    "승인 원본의 설명",
                    listOf(
                        source,
                        description,
                    ),
                ),
            ),
            "승인 명제와 설명",
            null,
        )
        val success = ProjectSummarySuccess(
            DocsFixtures.NOTE_ID,
            DocsFixtures.SESSION_ID,
            "input-version",
            DocsFixtures.MEETING_ITEM_ID,
            1,
            3,
            body,
        )
        every { summary(user, workspace, project, null) } returns ProjectConceptSummaryResult(
            project,
            2,
            4,
            ProjectConceptSummaryStatus.FAILED,
            ProjectSummaryGeneration(
                DocsFixtures.ANALYSIS_ID,
                2,
                4,
                "MODEL_FAILED",
            ),
            success,
            true,
        )
        mockMvc.perform(
            get("$base/concept-summary", project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace).param("requestedBy", user),
        )
            .andExpect(status().isOk).andExpect(jsonPath("$.data.stale").value(true))
            .andDo(
                document(
                    "getProjectConceptSummary_Success",
                    resourceDetails = operationDetails("getProjectConceptSummary")
                        .responseSchema(Schema("ProjectConceptSummaryResponse")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter(
                                "projectId",
                                "선택 프로젝트",
                                project,
                            ),
                        ),
                        queryParameters(*scopeParameters()),

                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField(
                                    "data.projectId",
                                    "선택 프로젝트",
                                    project,
                                ),
                                number(
                                    "data.descriptionRevision",
                                    "현재 설명 판",
                                    0,
                                ),

                                number("data.approvalVersion", "현재 승인 판", 0),
                                fieldWithPath("data.status")
                                    .description("최신 요청의 상태")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = ProjectConceptSummaryStatus.entries.map { it.name },
                                    ),

                                obj(
                                    "data.generation",
                                    "최신 요청. 미접수 시 null",
                                    true,
                                ),
                                tsidField(
                                    "data.generation.requestId",
                                    "최신 요청",
                                    DocsFixtures.ANALYSIS_ID,
                                ),

                                number(
                                    "data.generation.descriptionRevision",
                                    "요청 설명 판",
                                    0,
                                ),
                                number(
                                    "data.generation.approvalVersion",
                                    "요청 승인 판",
                                    0,
                                ),

                                string(
                                    "data.generation.errorCode",
                                    "실패 코드",
                                    true,
                                ),
                                string(
                                    "data.generation.unavailableReason",
                                    "근거 부족 원문",
                                    true,
                                ),

                                obj(
                                    "data.result",
                                    "마지막 성공. 없으면 null",
                                    true,
                                ),
                                tsidField(
                                    "data.result.requestId",
                                    "성공 요청",
                                    success.requestId,
                                ),

                                tsidField(
                                    "data.result.runId",
                                    "성공 AI 실행",
                                    success.runId,
                                ),
                                string(
                                    "data.result.inputVersion",
                                    "AI 입력 버전",
                                ),

                                tsidField(
                                    "data.result.resultVersion",
                                    "AI 결과 버전",
                                    success.resultVersion,
                                ),
                                number(
                                    "data.result.descriptionRevision",
                                    "성공 생성 설명 판",
                                    0,
                                ),

                                number(
                                    "data.result.approvalVersion",
                                    "성공 생성 승인 판",
                                    0,
                                ),
                                obj("data.result.summary", "성공 요약 본문"),
                                fieldWithPath("data.result.summary.statements")
                                    .description("근거가 연결된 설명")
                                    .type(JsonFieldType.ARRAY),

                                string(
                                    "data.result.summary.statements[].section",
                                    "AI 요약 섹션",
                                ),
                                string(
                                    "data.result.summary.statements[].title",
                                    "설명 제목",
                                ),

                                string("data.result.summary.statements[].explanation", "파생 설명 본문"),
                                fieldWithPath("data.result.summary.statements[].sources")
                                    .description("생성 당시 근거")
                                    .type(JsonFieldType.ARRAY),

                                fieldWithPath("data.result.summary.statements[].sources[].type")
                                    .description("원본 종류")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = listOf(
                                            "DESCRIPTION",
                                            "APPROVED",
                                        ),
                                    ),

                                fieldWithPath("data.result.summary.statements[].sources[].revision")
                                    .description("DESCRIPTION 설명 판, 그 외 null")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        nullable = true,
                                        optional = true,
                                        contractRequired = true,
                                        minimum = 0,
                                    ),

                                *referenceFields("data.result.summary.statements[].sources[].item", true),
                                ids(
                                    "data.result.summary.statements[].sources[].evidence",
                                    "APPROVED 실제 근거 ID. 설명 출처는 빈 배열",
                                ),
                                string(
                                    "data.result.summary.criteria",
                                    "생성 기준 설명",
                                ),
                                string(
                                    "data.result.summary.unavailableReason",
                                    "성공 요약에서는 null",
                                    true,
                                ),

                                fieldWithPath("data.stale")
                                    .description("마지막 성공의 두 기준 판이 현재와 다르면 true. 성공 없으면 null")
                                    .docsField(
                                        JsonFieldType.BOOLEAN,
                                        nullable = true,
                                    ),

                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { summary(user, workspace, project, null) }
    }

    @Test
    fun `승인 판 뒤 변경분과 이어 읽기 계약을 생성합니다`() {
        val cursor = ProjectKnowledgeChangeCursorCodec.encode(4, DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID)
        every { changes(user, workspace, project, 2, null, 100) } returns
            ProjectKnowledgeChangesResult(4, listOf(item), listOf(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID), itemId)
        every { changes(user, workspace, project, 2, 3L to itemId, 100) } throws ProjectKnowledgeConflictException()

        mockMvc.perform(
            get("$base/changes", project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace).param("requestedBy", user).param("since", "2"),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].reference.itemId").value(itemId))
            .andExpect(jsonPath("$.data.endedItemIds[0]").value(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID))
            .andExpect(jsonPath("$.data.nextCursor").value("4:$itemId"))
            .andDo(
                document(
                    "getProjectKnowledgeChanges_Success",
                    resourceDetails = operationDetails("getProjectKnowledgeChanges")
                        .responseSchema(Schema("ProjectKnowledgeChangesResponse")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("projectId", "선택 프로젝트", project)),
                        queryParameters(
                            tsidParameter("workspaceId", "runtime workspace. 실제 소속을 서버에서 대조합니다", workspace),
                            tsidParameter("requestedBy", "runtime 요청자. 현재 멤버 권한을 서버에서 대조합니다", user),
                            parameterWithName("since").description("이 승인 판 뒤의 변경. 첫 따라잡기는 0")
                                .docsParameter(minimum = 0, example = 2, format = "int64"),
                            parameterWithName("cursor").description("앞 쪽의 nextCursor 그대로. 첫 쪽은 생략")
                                .docsParameter(
                                    optional = true,
                                    pattern = ProjectKnowledgeChangeCursorCodec.PATTERN,
                                    example = cursor,
                                ),
                            parameterWithName("limit").description("쪽 크기. 1..500, 기본 100")
                                .docsParameter(
                                    optional = true,
                                    minimum = 1,
                                    maximum = 500,
                                    format = "int32",
                                    example = 100,
                                ),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                number("data.approvalVersion", "이 응답이 본 승인 판. 마지막 쪽의 값이 다음 since", 0),
                                fieldWithPath("data.items").description("생기거나 바뀐 항목. 목록 조회와 같은 모양")
                                    .type(JsonFieldType.ARRAY),
                                *itemFields("data.items[]"),
                                ids("data.endedItemIds", "끝난 노드 ID. 색인에서 지운다"),
                                bool("data.hasMore", "다음 쪽이 있으면 true"),
                                fieldWithPath("data.nextCursor").optional().description("다음 쪽 커서. 마지막 쪽이면 null")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        contractRequired = true,
                                        pattern = ProjectKnowledgeChangeCursorCodec.PATTERN,
                                        example = cursor,
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        mockMvc.perform(
            get("$base/changes", project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace).param("requestedBy", user).param("since", "2")
                .param("cursor", "3:$itemId"),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("PROJECT_KNOWLEDGE_CONFLICT"))
            .andDo(
                document(
                    "getProjectKnowledgeChanges_ProjectKnowledgeConflictException",
                    resourceDetails = operationDetails(
                        "getProjectKnowledgeChanges",
                    ).responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("projectId", "선택 프로젝트", project)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `회의록 전용 항목 변경분과 이어 읽기 계약을 생성합니다`() {
        val path = "/internal/v1/projects/{projectId}/meeting-records/changes"
        val cursor = ProjectKnowledgeChangeCursorCodec.encode(4, itemId)
        val change = MeetingRecordChange(
            itemId = itemId,
            revision = 2,
            noteId = DocsFixtures.NOTE_ID,
            approvalVersion = 3,
            kind = ProposalKind.ACTION_ITEM,
            content = "결제 재시도 정책 문서를 정리한다",
            assignee = Assignee.user(user),
            due = LocalDate.parse("2026-11-01"),
            evidence = listOf(DocsFixtures.SEGMENT_ID),
        )
        val resolved = ResolvedAssignee.Person(AssigneeType.USER, user, "한지원", ASSIGNEE_IMAGE)
        every { recordChanges(user, workspace, project, 2, null, 100) } returns
            MeetingRecordChangesResult(4, listOf(MeetingRecordChangesResult.Item(change, resolved)), itemId)
        every { recordChanges(user, workspace, project, 2, 3L to itemId, 100) } throws
            ProjectKnowledgeConflictException()

        mockMvc.perform(
            get(path, project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace).param("requestedBy", user).param("since", "2"),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].itemId").value(itemId))
            .andExpect(jsonPath("$.data.items[0].approvalVersion").value(3))
            .andExpect(jsonPath("$.data.items[0].assignee.name").value("한지원"))
            .andExpect(jsonPath("$.data.nextCursor").value(cursor))
            .andDo(
                document(
                    "getMeetingRecordChanges_Success",
                    resourceDetails = operationDetails("getMeetingRecordChanges")
                        .responseSchema(Schema("MeetingRecordChangesResponse")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("projectId", "선택 프로젝트", project)),
                        queryParameters(
                            tsidParameter("workspaceId", "runtime workspace. 실제 소속을 서버에서 대조합니다", workspace),
                            tsidParameter("requestedBy", "runtime 요청자. 현재 멤버 권한을 서버에서 대조합니다", user),
                            parameterWithName("since").description("이 승인 판 뒤에 승인된 항목. 첫 따라잡기는 0")
                                .docsParameter(minimum = 0, example = 2, format = "int64"),
                            parameterWithName("cursor").description("앞 쪽의 nextCursor 그대로. 첫 쪽은 생략")
                                .docsParameter(
                                    optional = true,
                                    pattern = ProjectKnowledgeChangeCursorCodec.PATTERN,
                                    example = cursor,
                                ),
                            parameterWithName("limit").description("쪽 크기. 1..500, 기본 100")
                                .docsParameter(
                                    optional = true,
                                    minimum = 1,
                                    maximum = 500,
                                    format = "int32",
                                    example = 100,
                                ),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                number("data.approvalVersion", "이 응답이 본 프로젝트 승인 판. 마지막 쪽의 값이 다음 since", 0),
                                fieldWithPath("data.items").description("승인된 회의록 전용 결정·할 일. 항목 ID 오름차순")
                                    .type(JsonFieldType.ARRAY),
                                tsidField("data.items[].itemId", "검토 항목 ID", itemId),
                                number("data.items[].revision", "검토 항목 판", 1),
                                tsidField("data.items[].noteId", "항목이 나온 회의", DocsFixtures.NOTE_ID),
                                number("data.items[].approvalVersion", "이 항목을 승인한 판", 1),
                                fieldWithPath("data.items[].kind").description("결정 또는 할 일")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = listOf(ProposalKind.DECISION.name, ProposalKind.ACTION_ITEM.name),
                                    ),
                                string("data.items[].content", "항목 내용"),
                                *assigneeFields(
                                    "data.items[].assignee",
                                    "할 일 담당. 회의 라벨은 조회 시점 화자 지정으로 풉니다. 결정이거나 담당이 없으면 null",
                                ),
                                dueField("data.items[].due", "할 일 기한. 결정이거나 기한이 없으면 null"),
                                ids("data.items[].evidence", "인용 발화 ID. 원문은 싣지 않는다"),
                                bool("data.hasMore", "다음 쪽이 있으면 true"),
                                fieldWithPath("data.nextCursor").optional().description("다음 쪽 커서. 마지막 쪽이면 null")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        contractRequired = true,
                                        pattern = ProjectKnowledgeChangeCursorCodec.PATTERN,
                                        example = cursor,
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        mockMvc.perform(
            get(path, project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace).param("requestedBy", user).param("since", "2")
                .param("cursor", "3:$itemId"),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("PROJECT_KNOWLEDGE_CONFLICT"))
            .andDo(
                document(
                    "getMeetingRecordChanges_ProjectKnowledgeConflictException",
                    resourceDetails = operationDetails("getMeetingRecordChanges")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("projectId", "선택 프로젝트", project)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `목록 승인 판 충돌과 원본 불일치의 오류 계약을 생성합니다`() {
        every { list(user, workspace, project, ProjectKnowledgeListQuery(approvalVersion = 3)) } throws
            ProjectKnowledgeConflictException()
        documentListError("ProjectKnowledgeConflictException", 409, "PROJECT_KNOWLEDGE_CONFLICT")
        every { list(user, workspace, project, ProjectKnowledgeListQuery(approvalVersion = 3)) } throws
            ProjectKnowledgeUnavailableException()
        documentListError("ProjectKnowledgeUnavailableException", 503, "PROJECT_KNOWLEDGE_UNAVAILABLE")
    }

    @Test
    fun `목록 크기 검증 실패는 저장 조회를 호출하지 않습니다`() {
        mockMvc.perform(
            get("$base/items", project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace).param("requestedBy", user).param("limit", "0"),
        )
            .andExpect(status().isBadRequest)
        verify(exactly = 0) { list(any(), any(), any(), any()) }
    }

    @Test
    fun `cursor와 판 또는 생략 영역이 모순되면 저장 조회를 호출하지 않습니다`() {
        mockMvc.perform(
            get("$base/items", project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace).param("requestedBy", user).param("afterItemId", itemId),
        ).andExpect(status().isBadRequest)
        for ((cursor, limit) in listOf("afterRelationId" to "relationLimit", "afterEvidenceId" to "evidenceLimit")) {
            mockMvc.perform(
                get("$base/items/{itemId}", project, itemId).header("X-Internal-Token", "test-internal-token")
                    .param("workspaceId", workspace).param("requestedBy", user)
                    .param("approvalVersion", "1").param(cursor, itemId).param(limit, "0"),
            ).andExpect(status().isBadRequest)
        }
        verify(exactly = 0) { list(any(), any(), any(), any()) }
        verify(exactly = 0) { detail(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `필수 runtime 값 누락과 잘못된 판 타입은 요청 오류입니다`() {
        mockMvc.perform(
            get("$base/items", project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace),
        )
            .andExpect(status().isBadRequest)
        mockMvc.perform(
            get("$base/items", project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace).param("requestedBy", user).param("approvalVersion", "not-number"),
        )
            .andExpect(status().isBadRequest)
        verify(exactly = 0) { list(any(), any(), any(), any()) }
    }

    @Test
    fun `상세와 요약의 기준 판 충돌을 각각 문서화합니다`() {
        every { detail(user, workspace, project, itemId, ProjectKnowledgeDetailQuery()) } throws
            ProjectKnowledgeConflictException()
        documentReadError("getProjectKnowledge", "items/{itemId}", "ProjectKnowledgeConflictException", 409)
        every { detail(user, workspace, project, itemId, ProjectKnowledgeDetailQuery()) } throws
            ProjectKnowledgeItemNotFoundException()
        documentReadError("getProjectKnowledge", "items/{itemId}", "ProjectKnowledgeItemNotFoundException", 404)
        every { summary(user, workspace, project, null) } throws ProjectKnowledgeConflictException()
        documentReadError("getProjectConceptSummary", "concept-summary", "ProjectKnowledgeConflictException", 409)
    }

    private fun documentReadError(operation: String, suffix: String, error: String, code: Int) {
        val parameters = mutableListOf(tsidParameter("projectId", "선택 프로젝트", project))
        val arguments = mutableListOf(project)
        if (suffix.contains("{itemId}")) {
            parameters.add(tsidParameter("itemId", "승인 항목", itemId))
            arguments.add(itemId)
        }
        mockMvc.perform(
            get("$base/$suffix", *arguments.toTypedArray())
                .header(
                    "X-Internal-Token",
                    "test-internal-token",
                ).param("workspaceId", workspace).param("requestedBy", user),
        )
            .andExpect(status().`is`(code))
            .andDo(
                document(
                    "${operation}_$error",
                    resourceDetails = operationDetails(operation)
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(*parameters.toTypedArray()),
                        queryParameters(*scopeParameters()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun documentListError(suffix: String, code: Int, error: String) {
        mockMvc.perform(
            get("$base/items", project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace).param("requestedBy", user).param("approvalVersion", "3"),
        )
            .andExpect(status().`is`(code)).andExpect(jsonPath("$.error.code").value(error))
            .andDo(
                document(
                    "listProjectKnowledge_$suffix",
                    resourceDetails = operationDetails("listProjectKnowledge")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter(
                                "projectId",
                                "선택 프로젝트",
                                project,
                            ),
                        ),
                        queryParameters(*scopeParameters()),

                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `관계 확장의 홉과 잘림 계약을 생성합니다`() {
        every { expand(user, workspace, project, relationsQuery()) } returns
            ProjectKnowledgeRelationsResult(
                4,
                listOf(TraversedKnowledgeRelation(1, traversed)),
                listOf(item, endpointItem),
                true,
                2,
            )
        mockMvc.perform(
            get("$base/relations", project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace).param("requestedBy", user).param("approvalVersion", "4")
                .param("itemId", itemId).param("direction", "BOTH").param("kind", "NEW_KIND")
                .param("hops", "2").param("limit", "50").param("currentOnly", "true"),
        )
            .andExpect(status().isOk).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.relations[0].hop").value(1))
            .andExpect(jsonPath("$.data.truncatedAtHop").value(2))
            // 관계의 양 끝점이 모두 items 에 있어야 한다.
            .andExpect(jsonPath("$.data.items[0].reference.itemId").value(itemId))
            .andExpect(jsonPath("$.data.items[1].reference.itemId").value(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID))
            .andDo(
                document(
                    "expandProjectKnowledgeRelations_Success",
                    resourceDetails = operationDetails("expandProjectKnowledgeRelations")
                        .responseSchema(Schema("ProjectKnowledgeRelationsResponse")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("projectId", "선택 프로젝트", project)),
                        queryParameters(*traversalParameters()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                number("data.approvalVersion", "이 결과의 승인 기준 판", 0),
                                fieldWithPath("data.relations")
                                    .description("닿은 관계. 홉이 붙고 근거는 없습니다")
                                    .type(JsonFieldType.ARRAY),
                                *traversedRelationFields("data.relations[]"),
                                fieldWithPath("data.items")
                                    .description("돌려준 관계의 끝점 항목. 근거는 없습니다")
                                    .type(JsonFieldType.ARRAY),
                                *traversedItemFields("data.items[]"),
                                bool("data.truncated", "상한에 걸려 멈췄는지. 이어 읽을 페이지라는 뜻이 아닙니다"),
                                fieldWithPath("data.truncatedAtHop")
                                    .description("멈춘 홉. 안 잘렸으면 null")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        optional = true,
                                        contractRequired = true,
                                        nullable = true,
                                        format = "int32",
                                        minimum = 1,
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { expand(user, workspace, project, relationsQuery()) }
    }

    @Test
    fun `관계 확장의 판 충돌과 없는 항목을 문서화합니다`() {
        every { expand(user, workspace, project, relationsQuery()) } throws ProjectKnowledgeConflictException()
        documentRelationsError("ProjectKnowledgeConflictException", 409, "PROJECT_KNOWLEDGE_CONFLICT")
        every { expand(user, workspace, project, relationsQuery()) } throws ProjectKnowledgeItemNotFoundException()
        documentRelationsError("ProjectKnowledgeItemNotFoundException", 404, "NOT_FOUND")
    }

    @Test
    fun `관계 확장은 설정 상한을 넘으면 요청 오류입니다`() {
        every { expand(user, workspace, project, relationsQuery()) } throws
            ProjectKnowledgeTraversalInvalidException()
        documentRelationsError("BadRequest", 400, "BAD_REQUEST")
    }

    @Test
    fun `관계 확장의 필수 값 누락과 중복 항목은 저장 조회를 호출하지 않습니다`() {
        for (missing in listOf("itemId", "hops", "limit")) {
            val parameters = mutableMapOf(
                "approvalVersion" to "4",
                "itemId" to itemId,
                "hops" to "2",
                "limit" to "50",
            )
            parameters.remove(missing)
            val request = get("$base/relations", project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace).param("requestedBy", user)
            parameters.forEach { (name, value) -> request.param(name, value) }
            mockMvc.perform(request).andExpect(status().isBadRequest)
        }
        mockMvc.perform(
            get("$base/relations", project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace).param("requestedBy", user).param("approvalVersion", "4")
                .param("itemId", itemId).param("itemId", itemId).param("hops", "2").param("limit", "50"),
        )
            .andExpect(status().isBadRequest)
        verify(exactly = 0) { expand(any(), any(), any(), any()) }
    }

    private fun documentRelationsError(error: String, code: Int, errorCode: String) {
        mockMvc.perform(
            get("$base/relations", project).header("X-Internal-Token", "test-internal-token")
                .param("workspaceId", workspace).param("requestedBy", user).param("approvalVersion", "4")
                .param("itemId", itemId).param("direction", "BOTH").param("kind", "NEW_KIND")
                .param("hops", "2").param("limit", "50").param("currentOnly", "true"),
        )
            .andExpect(status().`is`(code)).andExpect(jsonPath("$.error.code").value(errorCode))
            .andDo(
                document(
                    "expandProjectKnowledgeRelations_$error",
                    resourceDetails = operationDetails("expandProjectKnowledgeRelations")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("projectId", "선택 프로젝트", project)),
                        queryParameters(*traversalParameters()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun relationsQuery() = ProjectKnowledgeRelationsQuery(
        4,
        listOf(itemId),
        RelationDirection.BOTH,
        listOf("NEW_KIND"),
        2,
        50,
        true,
    )

    private fun traversalParameters() = arrayOf(
        tsidParameter("workspaceId", "runtime workspace. 실제 소속을 서버에서 대조합니다", workspace),
        tsidParameter("requestedBy", "runtime 요청자. 현재 멤버 권한을 서버에서 대조합니다", user),
        parameterWithName("approvalVersion")
            .description("선택입니다. 주면 그 판이 아닐 때 409, 생략하면 현재 판으로 읽습니다")
            .docsParameter(optional = true, minimum = 0, example = 4, format = "int64"),
        parameterWithName("itemId")
            .description("확장을 시작할 항목. `itemId=A&itemId=B` 로 반복합니다. 판은 안 받습니다")
            .docsParameter(
                itemType = "string",
                itemPattern = DocsFixtures.TSID_PATTERN,
                itemExample = itemId,
                example = itemId,
            ),
        parameterWithName("direction")
            .description("확장 방향. 기본 BOTH")
            .docsParameter(
                optional = true,
                example = "BOTH",
                enumValues = RelationDirection.entries.map { it.name },
            ),
        parameterWithName("kind")
            .description("관계 종류 필터. `kind=A&kind=B` 로 반복합니다. 서버는 뜻을 해석하지 않습니다")
            .docsParameter(optional = true, itemType = "string", itemExample = "NEW_KIND", example = "NEW_KIND"),
        parameterWithName("hops")
            .description("넓힐 단계 수. 필수이며 설정 상한을 넘으면 400")
            .docsParameter(minimum = 1, example = 2, format = "int32"),
        parameterWithName("limit")
            .description("돌려줄 관계 수 상한. 필수이며 설정 상한을 넘으면 400")
            .docsParameter(minimum = 1, example = 50, format = "int32"),
        parameterWithName("currentOnly")
            .description("기본 true. false는 지난 관계도 포함합니다")
            .docsParameter(optional = true, example = "true", enumValues = listOf("true", "false")),
    )

    private fun traversedRelationFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        fieldWithPath("$prefix.hop")
            .description("이 관계에 처음 닿은 단계. 1부터")
            .docsField(JsonFieldType.NUMBER, format = "int32", minimum = 1),
        tsidField("$prefix.id", "승인 관계 ID", DocsFixtures.KNOWLEDGE_RELATION_ID),
        *referenceFields("$prefix.source"),
        *referenceFields("$prefix.target"),
        string("$prefix.kind", "관계 종류. 열린 문자열입니다"),
        string("$prefix.label", "생성 당시 관계 이름"),
        number("$prefix.definitionVersion", "관계 정의 판", 1),
        string("$prefix.reason", REASON_DESCRIPTION, true),
        string("$prefix.conditions", "관계 조건", true),
        bool("$prefix.current", "현재 유효 여부"),
    )

    private fun traversedItemFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        *referenceFields("$prefix.reference"),
        fieldWithPath("$prefix.kind")
            .description("승인 항목 종류")
            .docsField(JsonFieldType.STRING, enumValues = ProposalKind.entries.map { it.name }),
        string("$prefix.content", "승인 내용"),
        bool("$prefix.current", "현재 유효 여부. 업무 상태와 별개"),
        // 배열 원소 하나라도 값이 null 이면 REST Docs 가 그 경로를 없는 것으로 본다. 실제 응답에는
        // 키가 null 로 실리므로 계약에서는 required 로 남긴다.
        fieldWithPath("$prefix.taskStatus")
            .description("업무만 OPEN/COMPLETED/CANCELLED, 그 외 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                enumValues = KnowledgeTaskStatus.entries.map { it.name },
            ),
        *assigneeFields("$prefix.assignee", "할 일 담당. 회의 라벨은 조회 시점 화자 지정으로 풉니다. 할 일이 아니면 null"),
        dueField("$prefix.due", "할 일 기한. 할 일이 아니면 null"),
    )

    private fun operationDetails(operation: String) = resourceDetails().tag("ProjectKnowledge")
        .summary(
            when (operation) {
                "listProjectKnowledge" -> "프로젝트 승인 항목 목록"

                "getProjectKnowledge" -> "승인 항목과 직접 관계·근거 조회"

                "getProjectKnowledgeChanges" ->
                    "since 판 뒤에 생기거나 바뀐 항목과 끝난 항목 ID 를 ID 오름차순으로 냅니다. 바뀐 뒤 끝난 항목은 끝난 쪽에만 있습니다. " +
                        "이어 읽기는 첫 쪽의 판에 고정되고 판이 오르면 409 입니다. 할 일 판에 승인 판을 적기 전의 사람 변경보다 앞선 since 는 전체를 돌려줍니다."

                "expandProjectKnowledgeRelations" -> "승인 관계 홉 제한 확장 조회"

                "getMeetingRecordChanges" -> "승인 판 뒤 승인된 회의록 전용 결정·할 일 조회"

                "getProjectKnowledgeChanges" -> "승인 판 뒤 바뀐 승인 항목 조회"

                else -> "프로젝트 개념 요약 조회"
            },
        )
        .description(
            when (operation) {
                "listProjectKnowledge" -> "권한·프로젝트 소속을 확인합니다. ID 오름차순이며 이어 읽기의 승인 판 변경은 409입니다."

                "getProjectKnowledge" -> "관계·전체 직접 근거는 독립 페이지입니다. limit=0 봉투는 null입니다. 승인 판 변경은 409입니다."

                "expandProjectKnowledgeRelations" ->
                    "항목 묶음에서 홉만큼 넓혀 관계와 끝점을 냅니다. 근거와 이어 읽기는 없고, 상한을 넘으면 잘림과 멈춘 홉을 싣습니다."

                "getMeetingRecordChanges" ->
                    "회의록에 포함했지만 프로젝트에 반영하지 않은 결정·할 일을 승인 판으로 따라잡습니다. 반영된 항목은 지식 변경분에 " +
                        "있습니다. 권한·이어 읽기·409 는 지식 변경분과 같고 끝난 항목 목록은 없습니다(노트 삭제로만 사라짐)."

                else -> "무변경 조회입니다. 최신 요청 상태와 마지막 성공을 분리하며 성공 기준 판이 현재와 다르면 stale=true입니다."
            },
        )

    private fun scopeParameters() = arrayOf(
        tsidParameter("workspaceId", "runtime workspace. 실제 소속을 서버에서 대조합니다", workspace),
        tsidParameter("requestedBy", "runtime 요청자. 현재 멤버 권한을 서버에서 대조합니다", user),
        parameterWithName("approvalVersion")
            .description("최초에는 생략 가능. 이어 읽기는 동일 판 필수, 변경은 409")
            .docsParameter(
                optional = true,
                minimum = 0,
                example = 4,
                format = "int64",
            ),

    )

    private fun itemFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        *referenceFields("$prefix.reference"),
        fieldWithPath("$prefix.kind")
            .description("승인 항목 종류")
            .docsField(
                JsonFieldType.STRING,
                enumValues = ProposalKind.entries.map { it.name },
            ),

        string("$prefix.content", "승인 내용"),
        bool("$prefix.current", "현재 유효 여부. 업무 상태와 별개"),
        fieldWithPath("$prefix.taskStatus")
            .description("업무만 OPEN/COMPLETED/CANCELLED, 그 외 null")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                enumValues = KnowledgeTaskStatus.entries.map { it.name },
            ),

        *assigneeFields("$prefix.assignee", "할 일 담당. 회의 라벨은 조회 시점 화자 지정으로 풉니다. 할 일이 아니면 null"),
        dueField("$prefix.due", "할 일 기한. 할 일이 아니면 null"),
        ids(
            "$prefix.evidence",
            "근거 발화 ID. segmentId 와 같습니다",
        ),

    )
    private fun referenceFields(prefix: String, nullable: Boolean = false): Array<FieldDescriptor> = arrayOf(
        obj(prefix, "승인 항목 참조", nullable),
        fieldWithPath("$prefix.type")
            .description("승인 항목 참조 종류")
            .docsField(
                JsonFieldType.STRING,
                enumValues = listOf("APPROVED"),
            ),

        tsidField("$prefix.itemId", "원장과 별개인 승인 항목 ID", itemId),
        number("$prefix.revision", "참조 승인 항목 판", 1),
    )
    private fun pageFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        bool("$prefix.hasMore", "이 봉투에 남은 항목 존재 여부"),
        tsidField("$prefix.nextAfterId", "더 읽을 때 마지막 실제 ID, 끝이면 null", itemId, nullable = true),
    )
    private fun obj(path: String, description: String, nullable: Boolean = false) = fieldWithPath(path)
        .description(description)
        .docsField(JsonFieldType.OBJECT, optional = nullable, contractRequired = nullable, nullable = nullable)
    private fun string(path: String, description: String, nullable: Boolean = false) = fieldWithPath(path)
        .description(description)
        .docsField(JsonFieldType.STRING, optional = nullable, contractRequired = nullable, nullable = nullable)
    private fun number(path: String, description: String, minimum: Int) = fieldWithPath(path)
        .description(description)
        .docsField(JsonFieldType.NUMBER, format = "int64", minimum = minimum)
    private fun bool(path: String, description: String) = fieldWithPath(path)
        .description(description)
        .type(JsonFieldType.BOOLEAN)
    private fun ids(path: String, description: String) = fieldWithPath(path)
        .description(description)
        .docsField(
            JsonFieldType.ARRAY,
            itemType = "string",
            itemPattern = DocsFixtures.TSID_PATTERN,
            itemExample = DocsFixtures.SEGMENT_ID,
        )
}

private const val REASON_DESCRIPTION =
    "관계 이유. 회의에서 온 관계(실시간 판정)는 null 일 수 있다 — 빈 값을 오류로 다루지 말고 양 끝 항목의 근거를 본다"
