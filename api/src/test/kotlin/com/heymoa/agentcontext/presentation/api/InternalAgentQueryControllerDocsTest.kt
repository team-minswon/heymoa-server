package com.heymoa.agentcontext.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.heymoa.agentchat.application.AgentScopeHandler
import com.heymoa.agentcontext.application.ExpandAgentProposalRelationsService
import com.heymoa.agentcontext.application.GetAgentAgendaPageService
import com.heymoa.agentcontext.application.GetAgentKnowledgeCandidatesService
import com.heymoa.agentcontext.application.GetAgentKnowledgePageService
import com.heymoa.agentcontext.application.GetAgentKnowledgeRelationsService
import com.heymoa.agentcontext.application.GetAgentKnowledgeSourceService
import com.heymoa.agentcontext.application.GetAgentMeetingLinksService
import com.heymoa.agentcontext.application.GetAgentMeetingPageService
import com.heymoa.agentcontext.application.GetAgentProposalCandidatesService
import com.heymoa.agentcontext.application.GetAgentProposalPageService
import com.heymoa.agentcontext.application.GetAgentProposalSourceService
import com.heymoa.agentcontext.application.GetAgentTaskCandidatesService
import com.heymoa.agentcontext.application.GetAgentTaskPageService
import com.heymoa.agentcontext.application.GetAgentTranscriptPageService
import com.heymoa.agentcontext.application.dto.AgentAgendaPage
import com.heymoa.agentcontext.application.dto.AgentCandidates
import com.heymoa.agentcontext.application.dto.AgentKnowledgeCandidatesQuery
import com.heymoa.agentcontext.application.dto.AgentKnowledgeCandidatesResult
import com.heymoa.agentcontext.application.dto.AgentKnowledgeQuery
import com.heymoa.agentcontext.application.dto.AgentKnowledgeSource
import com.heymoa.agentcontext.application.dto.AgentKnowledgeSourceQuery
import com.heymoa.agentcontext.application.dto.AgentMeetingLinks
import com.heymoa.agentcontext.application.dto.AgentMeetingLinksQuery
import com.heymoa.agentcontext.application.dto.AgentMeetingPage
import com.heymoa.agentcontext.application.dto.AgentProposalGraph
import com.heymoa.agentcontext.application.dto.AgentProposalGraphQuery
import com.heymoa.agentcontext.application.dto.AgentProposalPage
import com.heymoa.agentcontext.application.dto.AgentProposalQuery
import com.heymoa.agentcontext.application.dto.AgentProposalSource
import com.heymoa.agentcontext.application.dto.AgentSpeaker
import com.heymoa.agentcontext.application.dto.AgentTranscriptPage
import com.heymoa.agentcontext.application.dto.InternalTranscriptSegmentProjection
import com.heymoa.agentcontext.application.dto.MeetingLinkReadPhase
import com.heymoa.agentcontext.application.dto.ProposalGraphContinuation
import com.heymoa.agentcontext.application.dto.TraversedProposalRelation
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.agentcontext.application.exception.AgentQueryItemNotFoundException
import com.heymoa.analysis.application.dto.EndedMeetingHeader
import com.heymoa.analysis.application.dto.KnowledgeNodeOrigin
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.note.application.dto.AgendaHeaderProjection
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.GetAgentTasksService
import com.heymoa.project.application.dto.KnowledgeTraversalContinuation
import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.project.application.dto.ProjectKnowledgeEvidence
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeListResult
import com.heymoa.project.application.dto.ProjectKnowledgePage
import com.heymoa.project.application.dto.ProjectKnowledgeRelation
import com.heymoa.project.application.dto.ProjectKnowledgeRelationsResult
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.RelationDirection
import com.heymoa.project.application.dto.TaskStatusCounts
import com.heymoa.project.application.dto.TraversedKnowledgeRelation
import com.heymoa.project.application.dto.WorkspaceTaskPage
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.proposal.application.dto.ProposalCitationRowProjection
import com.heymoa.proposal.application.dto.ProposalRelationProjection
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventDraft
import com.heymoa.proposal.domain.RelationEventType
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus
import com.heymoa.support.docs.AGENT_TOKEN
import com.heymoa.support.docs.AGENT_TOKEN_HEADER
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.agentReadResource
import com.heymoa.support.docs.assigneeFields
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.dueField
import com.heymoa.support.docs.externalAgentChangeFields
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class InternalAgentQueryControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var knowledgePages: GetAgentKnowledgePageService

    @Autowired private lateinit var knowledgeCandidates: GetAgentKnowledgeCandidatesService

    @Autowired private lateinit var knowledgeGraphs: GetAgentKnowledgeRelationsService

    @Autowired private lateinit var knowledgeSources: GetAgentKnowledgeSourceService

    @Autowired private lateinit var proposalSources: GetAgentProposalSourceService

    @Autowired private lateinit var proposalGraphs: ExpandAgentProposalRelationsService

    @Autowired private lateinit var proposalPages: GetAgentProposalPageService

    @Autowired private lateinit var proposalCandidates: GetAgentProposalCandidatesService

    @Autowired private lateinit var agendaPages: GetAgentAgendaPageService

    @Autowired private lateinit var meetingPages: GetAgentMeetingPageService

    @Autowired private lateinit var meetingLinks: GetAgentMeetingLinksService

    @Autowired private lateinit var taskPage: GetAgentTaskPageService

    @Autowired private lateinit var candidates: GetAgentTaskCandidatesService

    @Autowired private lateinit var transcript: GetAgentTranscriptPageService

    @Autowired private lateinit var scope: AgentScopeHandler
    private val user = DocsFixtures.MEMBER_ID
    private val workspace = DocsFixtures.WORKSPACE_ID
    private val turn = DocsFixtures.AGENT_TURN_ID
    private val taskId = DocsFixtures.MEETING_ITEM_ID
    private val filter = GetAgentTasksService.Query(null, null, null, null, false, false)
    private val taskSummary = "에이전트 할 일 조건·페이지 조회"
    private val taskDescription = "카드 범위와 업무 조건을 DB에서 적용하고 기한·ID 순으로 제한 조회한다. 한도 기본값과 최대값은 agent-query 설정을 따른다."
    private val candidateSummary = "에이전트 할 일 후보 원본 조회"
    private val candidateDescription = "후보를 원본 조건과 카드 범위로 거르고 입력 순위를 보존한다. 후보 묶음의 소진은 전체 의미 검색의 소진이 아니다."
    private val transcriptSummary = "에이전트 전체 전사 페이지 조회"
    private val transcriptDescription = "최초 끝 순번 이하만 순번순으로 읽는다. 다음 요청은 throughSequence와 nextAfterSequence를 보낸다. " +
        "과거 본문·화자의 고정은 보장하지 않는다."

    @BeforeEach
    fun noCards() {
        every { scope.visibleProjects(turn) } returns null
        every { scope.cardsOf(turn) } returns null
    }
    private val meetingSummary = "에이전트 끝난 회의 헤더 페이지 조회"
    private val meetingDescription = "카드 범위의 끝난 회의 제목만 시작 시각·ID 내림차순으로 읽는다. 다음 두 위치를 함께 유지한다."
    private val linksSummary = "에이전트 출발 회의의 연결 페이지 조회"
    private val linksDescription = "저장된 outgoing 연결이며 들어오는 연결 전체가 아니다. 실패 callback은 앞선 성공분을 사용하고 " +
        "성공한 0건은 그대로 반환한다. requestId·summaryRequestId·phase와 nextLinkIndex로 이어 읽는다. " +
        "위치는 meetingLinks·agendaLinks·conflicts 순이다. " +
        "삭제 후 전용 재연결과 그 대체 규칙은 포함하지 않는다. 빈 결과로 프로젝트 연결 부재를 판단하지 않는다. " +
        "callback 예산 소진은 nextBeforeCreatedAt와 nextBeforeRequestId로 재개한다. 새 스냅샷은 만들지 않는다."
    private val meetingPath = "/internal/v2/projects/{projectId}/query/meetings"
    private val linksPath = "$meetingPath/{sourceNoteId}/links"

    private val agendaSummary = "에이전트 안건 헤더 페이지 조회"
    private val agendaDescription = "문장·소속 명제 전체를 읽지 않고 노트의 안건 헤더를 ID 순으로 읽는다. " +
        "proposalId는 철회되지 않은 명제가 속한 안건을 찾는다. 명제는 별도 원본 페이지로 읽는다."
    private val knownAgendaSummary = "에이전트 안건 ID 직접 조회"
    private val knownAgendaDescription = "노트 안의 알려진 안건 ID를 목록 검색 없이 읽는다. 다른 노트의 안건은 반환하지 않는다."
    private val agendaPath = "/internal/v2/notes/{noteId}/query/agendas"
    private val knownAgendaPath = "$agendaPath/{agendaId}"

    private val proposalPath = "/internal/v2/notes/{noteId}/query/proposals"
    private val proposalCandidatePath = "/internal/v2/notes/{noteId}/query/proposal-candidates"
    private val proposalSummary = "에이전트 원본 명제 페이지 조회"
    private val proposalDescription = "노트·안건·현재 판·종류·상태 조건을 먼저 적용하고 원본 ID·판 순서로 읽는다. " +
        "currentOnly=false는 현재 판을 포함한 이력이다. 다음 ID와 판을 함께 유지한다."
    private val proposalCandidateSummary = "에이전트 원본 명제 후보 조회"
    private val proposalCandidateDescription = "AI 순위의 ID·판 배열을 원본 조건으로 판정하고 상대 순서를 보존한다. " +
        "각 배열은 같은 길이이며 ID·판 쌍은 중복되지 않는다. 긴 배열은 쉼표로 구분한다. " +
        "nextCandidateIndex로 재개하고 검사 경계나 묶음 소진을 전체 검색 소진으로 해석하지 않는다."

    private val proposalSourcePath = "$proposalPath/{proposalId}"
    private val proposalGraphPath = "/internal/v2/notes/{noteId}/query/proposal-relations"
    private val sourceSummary = "에이전트 명제 ID·근거·안건 직접 조회"
    private val sourceDescription = "알려진 원본 ID와 선택한 판을 직접 읽는다. 인용과 소속 안건은 별도 한도·위치로 읽는다. " +
        "인용의 역할·화자·원문은 보존하며 afterCitationId를 사용할 때 같은 revision을 지정한다."
    private val graphSummary = "에이전트 원본 명제 관계 확장"
    private val graphDescription = "저장된 관계 원장을 순차 확장하며 경로 조건과 목표 조건을 구분한다. " +
        "stopOnTarget=true는 루트부터 첫 일치 frontier에서 멈춘다. 모든 목표 충족이나 전체 목록 완료를 뜻하지 않는다. " +
        "false는 깊이·예산까지 일치를 모은다. 부분 페이지의 일치도 보존하며 모든 continuation을 이어 읽는다."

    private val knowledgePath = "/internal/v2/projects/{projectId}/query/knowledge"
    private val knowledgeCandidatePath = "/internal/v2/projects/{projectId}/query/knowledge-candidates"
    private val knowledgeGraphPath = "/internal/v2/projects/{projectId}/query/knowledge-relations"
    private val knowledgeSourcePath = "$knowledgePath/{itemId}"
    private val knowledgeSummary = "에이전트 승인 지식 페이지 조회"
    private val knowledgeDescription = "프로젝트·카드 범위와 종류를 적용해 승인 항목 ID 순으로 읽는다. " +
        "currentOnly=false는 끝난 노드와 현재 할 일 기록을 포함한다. 과거 할 일 판은 ID·revision으로 직접 읽는다. " +
        "기존 approvalVersion은 이어 읽을 때 유지하며 근거는 별도 페이지로 읽는다."
    private val knowledgeCandidateSummary = "에이전트 승인 지식 후보 원본 조회"
    private val knowledgeCandidateDescription = "AI 순위의 ID·판 쌍을 원본에서 판정하고 순서를 보존한다. " +
        "업무 조건을 지정하면 할 일만 결과로 고른다. 현재 후보가 없다고 과거 판 전체의 부재를 뜻하지 않는다. " +
        "nextCandidateIndex로 재개하며 lookahead 검사 경계와 후보 묶음 소진을 전체 검색 소진으로 해석하지 않는다."
    private val knowledgeGraphSummary = "에이전트 승인 지식 관계 확장"
    private val knowledgeGraphDescription = "승인 관계를 순차 확장한다. 대상의 담당·기한·상태는 중간 경로에 적용하지 않는다. " +
        "stopOnTarget=true는 루트부터 첫 일치 frontier에서 종료하며 모든 목표나 전체 목록 완료가 아니다. " +
        "false는 예산까지 일치를 모은다. 모든 continuation을 처리하고 상대 hopOffset을 누적한다."
    private val knowledgeSourceSummary = "에이전트 승인 항목 ID·근거·출처 직접 조회"
    private val knowledgeSourceDescription = "알려진 승인 항목 ID와 선택한 판을 직접 읽는다. 관계·전사 근거·승인 출처는 독립 페이지다. " +
        "과거 할 일 판의 직접 조회가 모든 연결 자료의 과거 상태 고정을 뜻하지 않는다. 기존 approvalVersion을 유지한다."

    @Test
    fun `승인 항목의 카드 범위와 ID 페이지 계약을 생성한다`() {
        every { knowledgePages(DocsFixtures.PROJECT_ID, null, null, null, 1, true, null) } returns
            ProjectKnowledgeListResult(1, ProjectKnowledgePage(listOf(knowledgeItem()), true, taskId))
        mockMvc.perform(read(knowledgePath, DocsFixtures.PROJECT_ID).queryParam("limit", "1"))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.items[0].reference.type").value("APPROVED"))
            .andDo(
                document(
                    identifier = "getAgentKnowledgePage_Success",
                    resourceDetails = agentReadResource(
                        knowledgeSummary,
                        knowledgeDescription,
                        "AgentKnowledgePageResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*knowledgeProjectPath()),
                        queryParameters(
                            *(
                                readParameters() + knowledgeFilterParameters() + listOf(
                                    tsidParameter(
                                        "afterItemId",
                                        "다음 nextItemId; approvalVersion 필수",
                                        taskId,
                                    ).docsParameter(optional = true),
                                )
                                ).toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                number("data.approvalVersion", "기존 프로젝트 승인 판", 1),
                                fieldWithPath("data.items").description("범위와 조건 안의 승인 항목")
                                    .docsField(JsonFieldType.ARRAY),
                                *knowledgeItemFields("data.items[]"),
                                bool("data.hasMore", "현재 범위의 다음 항목이 있음", true),
                                tsidField(
                                    "data.nextItemId",
                                    "다음 afterItemId; 끝이면 null",
                                    taskId,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { knowledgePages(DocsFixtures.PROJECT_ID, null, null, null, 1, true, null) }
    }

    @Test
    fun `기존 승인 판 충돌은 재조회가 필요한 충돌로 문서화한다`() {
        every { knowledgePages(DocsFixtures.PROJECT_ID, null, 0L, null, null, true, null) } throws
            ProjectKnowledgeConflictException()
        mockMvc.perform(read(knowledgePath, DocsFixtures.PROJECT_ID).queryParam("approvalVersion", "0"))
            .andExpect(status().isConflict).andExpect(jsonPath("$.error.code").value("PROJECT_KNOWLEDGE_CONFLICT"))
            .andDo(
                document(
                    identifier = "getAgentKnowledgePage_ProjectKnowledgeConflictException",
                    resourceDetails = agentReadResource(knowledgeSummary, knowledgeDescription, "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(*knowledgeProjectPath()),
                        queryParameters(
                            *(
                                readParameters() + knowledgeFilterParameters() + listOf(
                                    tsidParameter(
                                        "afterItemId",
                                        "다음 nextItemId; approvalVersion 필수",
                                        taskId,
                                    ).docsParameter(optional = true),
                                )
                                ).toTypedArray(),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        verify(exactly = 1) { knowledgePages(DocsFixtures.PROJECT_ID, null, 0L, null, null, true, null) }
    }

    @Test
    fun `승인 판 없는 목록 이어 읽기는 잘못된 요청으로 문서화한다`() {
        every { knowledgePages(DocsFixtures.PROJECT_ID, null, null, taskId, null, true, null) } throws
            AgentQueryInvalidException()
        mockMvc.perform(read(knowledgePath, DocsFixtures.PROJECT_ID).queryParam("afterItemId", taskId))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "getAgentKnowledgePage_AgentQueryInvalidException",
                    resourceDetails = agentReadResource(knowledgeSummary, knowledgeDescription, "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(*knowledgeProjectPath()),
                        queryParameters(
                            *(
                                readParameters() + knowledgeFilterParameters() + listOf(
                                    tsidParameter("afterItemId", "다음 nextItemId; approvalVersion 필수", taskId)
                                        .docsParameter(optional = true),
                                )
                                ).toTypedArray(),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        verify(exactly = 1) { knowledgePages(DocsFixtures.PROJECT_ID, null, null, taskId, null, true, null) }
    }

    @Test
    fun `승인 판 없는 관계와 근거 이어 읽기는 잘못된 요청으로 문서화한다`() {
        val query = AgentKnowledgeSourceQuery(afterRelationId = DocsFixtures.KNOWLEDGE_RELATION_ID)
        every { knowledgeSources(DocsFixtures.PROJECT_ID, taskId, null, query) } throws AgentQueryInvalidException()
        mockMvc.perform(
            read(knowledgeSourcePath, DocsFixtures.PROJECT_ID, taskId)
                .queryParam("afterRelationId", DocsFixtures.KNOWLEDGE_RELATION_ID),
        ).andExpect(status().isBadRequest).andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "getAgentKnowledgeSource_AgentQueryInvalidException",
                    resourceDetails = agentReadResource(
                        knowledgeSourceSummary,
                        knowledgeSourceDescription,
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*knowledgeProjectPath(), tsidParameter("itemId", "알려진 승인 항목", taskId)),
                        queryParameters(*knowledgeSourceParameters()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        verify(exactly = 1) { knowledgeSources(DocsFixtures.PROJECT_ID, taskId, null, query) }
    }

    @Test
    fun `승인 후보의 판과 AI 순서 및 업무 조건 계약을 생성한다`() {
        val query = AgentKnowledgeCandidatesQuery(
            listOf(KnowledgeReference(taskId, 1)),
            0,
            null,
            true,
            null,
            null,
            null,
        )
        every { knowledgeCandidates(user, DocsFixtures.PROJECT_ID, null, query) } returns
            AgentKnowledgeCandidatesResult(1, AgentCandidates(listOf(knowledgeItem()), null, 1, true))
        mockMvc.perform(
            read(knowledgeCandidatePath, DocsFixtures.PROJECT_ID)
                .queryParam("candidateIds", taskId).queryParam("candidateRevisions", "1"),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.batchExhausted").value(true))
            .andDo(
                document(
                    identifier = "getAgentKnowledgeCandidates_Success",
                    resourceDetails = agentReadResource(
                        knowledgeCandidateSummary,
                        knowledgeCandidateDescription,
                        "AgentKnowledgeCandidatesResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*knowledgeProjectPath()),
                        queryParameters(
                            *(
                                readParameters() + knowledgeFilterParameters() + candidateReferenceParameters() +
                                    filterParameters().filter {
                                        it.name !in setOf("requestedBy", "turnId", "projectId", "limit")
                                    }
                                ).toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                number("data.approvalVersion", "기존 프로젝트 승인 판", 1),
                                fieldWithPath("data.items").description("입력 순위의 승인 항목과 현재 할 일 판")
                                    .docsField(JsonFieldType.ARRAY),
                                *knowledgeItemFields("data.items[]"),
                                *candidatePositionFields(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { knowledgeCandidates(user, DocsFixtures.PROJECT_ID, null, query) }
    }

    @Test
    fun `승인 관계의 목표 일치와 분기별 이어 읽기를 문서화한다`() {
        val query = AgentKnowledgeQuery(
            listOf(taskId),
            approvalVersion = 1,
            targetItemIds = setOf(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID),
            stopOnTarget = false,
        )
        every { knowledgeGraphs(user, DocsFixtures.PROJECT_ID, null, query) } returns ProjectKnowledgeRelationsResult(
            1, listOf(TraversedKnowledgeRelation(1, knowledgeRelation())),
            listOf(knowledgeItem(), knowledgeItem(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID)),
            true, 1, KnowledgeTraversalStop.LIMIT, 1,
            listOf(KnowledgeTraversalContinuation(listOf(taskId), DocsFixtures.KNOWLEDGE_RELATION_ID, 1, 0)),
            setOf(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID), 1,
        )
        mockMvc.perform(
            read(knowledgeGraphPath, DocsFixtures.PROJECT_ID).queryParam("itemIds", taskId)
                .queryParam("approvalVersion", "1").queryParam("targetItemIds", DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID)
                .queryParam("stopOnTarget", "false"),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.stopReason").value("LIMIT"))
            .andDo(
                document(
                    identifier = "getAgentKnowledgeRelations_Success",
                    resourceDetails = agentReadResource(
                        knowledgeGraphSummary,
                        knowledgeGraphDescription,
                        "AgentKnowledgeRelationsResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*knowledgeProjectPath()),
                        queryParameters(
                            *(
                                readParameters() + traversalParameters() + knowledgeTargetParameters() +
                                    listOf(
                                        parameterWithName("itemIds").description("시작 승인 항목 ID 배열; 최소 하나")
                                            .docsParameter(
                                                itemType = "string",
                                                itemPattern = DocsFixtures.TSID_PATTERN,
                                                itemExample = taskId,
                                                example = taskId,
                                            ),
                                        parameterWithName("targetItemIds").description("결과로 고를 목표 ID; 경로 조건이 아님")
                                            .docsParameter(
                                                optional = true,
                                                itemType = "string",
                                                itemPattern = DocsFixtures.TSID_PATTERN,
                                                itemExample = DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID,
                                            ),
                                        approvalVersionParameter(),
                                        tsidParameter(
                                            "afterRelationId",
                                            "continuation의 afterRelationId",
                                            DocsFixtures.KNOWLEDGE_RELATION_ID,
                                        )
                                            .docsParameter(optional = true),
                                    )
                                ).toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                number("data.approvalVersion", "기존 프로젝트 승인 판", 1),
                                fieldWithPath("data.relations").description("경로 단계가 붙은 승인 관계")
                                    .docsField(JsonFieldType.ARRAY),
                                *knowledgeRelationFields("data.relations[]"),
                                fieldWithPath("data.items").description("허용된 경로의 끝점 항목")
                                    .docsField(JsonFieldType.ARRAY),
                                *knowledgeItemFields("data.items[]"),
                                fieldWithPath("data.matchedItemIds").description("이번 부분 페이지에서도 확인된 목표 일치")
                                    .docsField(
                                        JsonFieldType.ARRAY,
                                        itemType = "string",
                                        itemPattern = DocsFixtures.TSID_PATTERN,
                                        itemExample = DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID,
                                    ),
                                *traversalCoverageFields(),
                                fieldWithPath("data.continuations").description("전체 범위 수집 시 모든 분기를 처리")
                                    .docsField(JsonFieldType.ARRAY),
                                fieldWithPath("data.continuations[].itemIds").description("다음 요청 itemIds")
                                    .docsField(
                                        JsonFieldType.ARRAY,
                                        itemType = "string",
                                        itemPattern = DocsFixtures.TSID_PATTERN,
                                        itemExample = taskId,
                                    ),
                                tsidField(
                                    "data.continuations[].afterRelationId",
                                    "다음 관계 ID 위치; 첫 위치는 null 가능",
                                    DocsFixtures.KNOWLEDGE_RELATION_ID,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                                integer("data.continuations[].remainingHops", "다음 요청 hops", 1),
                                integer("data.continuations[].hopOffset", "현재 요청 기준 상대 깊이; 누적해서 사용", 0),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { knowledgeGraphs(user, DocsFixtures.PROJECT_ID, null, query) }
    }

    @Test
    fun `승인 항목의 전사 근거와 출처를 서로 다른 페이지로 문서화한다`() {
        val query = AgentKnowledgeSourceQuery(relationLimit = 1, evidenceLimit = 1, sourceLimit = 1)
        val evidence = ProjectKnowledgeEvidence(
            DocsFixtures.SEGMENT_ID,
            DocsFixtures.NOTE_ID,
            DocsFixtures.SEGMENT_ID,
            "승인 근거 원문",
            ProposalKey(taskId, 1),
            0,
        )
        val origin = KnowledgeNodeOrigin(
            DocsFixtures.MEETING_ITEM_ID, 1, ProposalKind.DECISION, "확정 결정", DocsFixtures.NOTE_ID,
            "주간 회의", DocsFixtures.OCCURRED_AT, null, ReviewOriginalProposalRef(taskId, 1),
        )
        every { knowledgeSources(DocsFixtures.PROJECT_ID, taskId, null, query) } returns AgentKnowledgeSource(
            1,
            knowledgeItem(),
            ProjectKnowledgePage(listOf(knowledgeRelation()), true, DocsFixtures.KNOWLEDGE_RELATION_ID),
            ProjectKnowledgePage(listOf(evidence), true, DocsFixtures.SEGMENT_ID),
            ProjectKnowledgePage(listOf(origin), true, DocsFixtures.MEETING_ITEM_ID),
            mapOf(DocsFixtures.SEGMENT_ID to AgentSpeaker("S1", DocsFixtures.PARTICIPANT_ID, user, null, "발언자")),
        )
        mockMvc.perform(
            read(knowledgeSourcePath, DocsFixtures.PROJECT_ID, taskId)
                .queryParam("relationLimit", "1").queryParam("evidenceLimit", "1").queryParam("sourceLimit", "1"),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.evidence.items[0].text").value("승인 근거 원문"))
            .andDo(
                document(
                    identifier = "getAgentKnowledgeSource_Success",
                    resourceDetails = agentReadResource(
                        knowledgeSourceSummary,
                        knowledgeSourceDescription,
                        "AgentKnowledgeSourceResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(
                            *knowledgeProjectPath(),
                            tsidParameter("itemId", "알려진 승인 항목", taskId),
                        ),
                        queryParameters(*knowledgeSourceParameters()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                number("data.approvalVersion", "기존 프로젝트 승인 판", 1),
                                fieldWithPath("data.item").description("선택한 승인 항목 판").docsField(JsonFieldType.OBJECT),
                                *knowledgeItemFields("data.item"),
                                *knowledgePageFields("data.relations", DocsFixtures.KNOWLEDGE_RELATION_ID),
                                *knowledgeRelationFields("data.relations.items[]"),
                                *knowledgePageFields("data.evidence", DocsFixtures.SEGMENT_ID),
                                tsidField("data.evidence.items[].segmentId", "원본 전사 ID", DocsFixtures.SEGMENT_ID),
                                tsidField("data.evidence.items[].noteId", "원본 노트", DocsFixtures.NOTE_ID),
                                fieldWithPath("data.evidence.items[].text").description("원문 발언")
                                    .docsField(JsonFieldType.STRING, example = "승인 근거 원문"),
                                fieldWithPath("data.evidence.items[].atMs").description("회의 축 시작 ms; 모르면 null")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        format = "int64",
                                        minimum = 0,
                                        example = 0,
                                    ),
                                *agentSpeakerFields("data.evidence.items[].speaker"),
                                *knowledgePageFields("data.origins", DocsFixtures.MEETING_ITEM_ID),
                                tsidField(
                                    "data.origins.items[].sourceItemId",
                                    "승인 출처 항목 ID",
                                    DocsFixtures.MEETING_ITEM_ID,
                                ),
                                number("data.origins.items[].revision", "출처 항목의 판", 1),
                                fieldWithPath("data.origins.items[].kind").description("출처 항목 종류")
                                    .docsField(JsonFieldType.STRING, enumValues = ProposalKind.entries.map { it.name }),
                                fieldWithPath("data.origins.items[].content").description("확정 내용")
                                    .docsField(JsonFieldType.STRING, example = "확정 결정"),
                                tsidField(
                                    "data.origins.items[].noteId",
                                    "출처 회의; 삭제 후 null",
                                    DocsFixtures.NOTE_ID,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                                fieldWithPath("data.origins.items[].noteTitle").description("회의 제목; 삭제 후 null")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        example = "주간 회의",
                                    ),
                                instantField("data.origins.items[].approvedAt", "승인 시각"),
                                fieldWithPath("data.origins.items[].endedAt").description("종료 시각; 현재 유효하면 null")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        format = "date-time",
                                        example = DocsFixtures.OCCURRED_AT.toString(),
                                    ),
                                fieldWithPath("data.origins.items[].originalProposal").description("있으면 원장 원본 참조")
                                    .docsField(
                                        JsonFieldType.OBJECT,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                    ),
                                tsidField(
                                    "data.origins.items[].originalProposal.proposalId",
                                    "원본 명제 ID",
                                    taskId,
                                    optional = true,
                                    contractRequired = true,
                                ),
                                fieldWithPath("data.origins.items[].originalProposal.revision").description("원본 명제 판")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        optional = true,
                                        contractRequired = true,
                                        format = "int64",
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { knowledgeSources(DocsFixtures.PROJECT_ID, taskId, null, query) }
    }

    private fun knowledgeProjectPath() = arrayOf(tsidParameter("projectId", "대상 프로젝트", DocsFixtures.PROJECT_ID))

    private fun approvalVersionParameter() = parameterWithName("approvalVersion")
        .description("기존 승인 판; 목록·직접 관계·근거 커서에는 필수, 변경되면 409")
        .docsParameter(optional = true, minimum = 0, format = "int64", example = 1)

    private fun knowledgeFilterParameters(): List<ParameterDescriptor> = listOf(
        approvalVersionParameter(),
        parameterWithName("currentOnly").description("기본 true; false는 끝난 노드와 현재 할 일 기록을 함께 읽음")
            .docsParameter(optional = true, enumValues = listOf("true", "false"), example = "true"),
        parameterWithName("kind").description("승인 항목 종류")
            .docsParameter(optional = true, enumValues = ProposalKind.entries.map { it.name }, example = "DECISION"),
        parameterWithName("limit").description("기본값·상한은 agent-query 설정")
            .docsParameter(optional = true, minimum = 1, format = "int32", example = 12),
    )

    private fun knowledgeTargetParameters(): List<ParameterDescriptor> = listOf(
        parameterWithName("targetStatus").description("결과로 고를 할 일 상태; 중간 경로에는 미적용")
            .docsParameter(optional = true, enumValues = KnowledgeTaskStatus.entries.map { it.name }, example = "OPEN"),
        parameterWithName("targetAssignee").description("목표 할 일의 none·me·계정 ID; 기존 화자 지정 해석 포함")
            .docsParameter(optional = true, example = "me"),
        parameterWithName("targetDueBefore").description("목표 할 일의 기한이 이 날짜보다 앞섬")
            .docsParameter(optional = true, format = "date", example = "2026-09-18"),
        parameterWithName("targetDueMissing").description("목표 할 일이 기한 없음; 기본 false")
            .docsParameter(optional = true, enumValues = listOf("true", "false"), example = "false"),
        parameterWithName("targetOverdue").description("미완료이며 오늘 이전 기한인 목표 할 일; 기본 false")
            .docsParameter(optional = true, enumValues = listOf("true", "false"), example = "false"),
    )

    private fun knowledgeSourceParameters() = (
        readParameters() + listOf(
            approvalVersionParameter(),
            parameterWithName("revision").description("생략하면 현재 판; 과거 할 일 판 직접 조회 가능")
                .docsParameter(optional = true, minimum = 1, format = "int64", example = 1),
            tsidParameter("afterRelationId", "다음 관계 위치", DocsFixtures.KNOWLEDGE_RELATION_ID)
                .docsParameter(optional = true),
            parameterWithName("relationLimit").description("관계 페이지; max-limit 이하")
                .docsParameter(optional = true, minimum = 1, format = "int32", example = 1),
            tsidParameter("afterEvidenceId", "다음 근거 위치", DocsFixtures.SEGMENT_ID).docsParameter(optional = true),
            parameterWithName("evidenceLimit").description("근거 페이지; evidence-page-size 이하")
                .docsParameter(optional = true, minimum = 1, format = "int32", example = 1),
            tsidParameter("afterSourceItemId", "다음 승인 출처 위치", DocsFixtures.MEETING_ITEM_ID)
                .docsParameter(optional = true),
            parameterWithName("sourceLimit").description("출처 페이지; max-limit 이하")
                .docsParameter(optional = true, minimum = 1, format = "int32", example = 1),
        )
        ).toTypedArray()

    private fun knowledgeItem(itemId: String = taskId) = ProjectKnowledgeItem(
        KnowledgeReference(itemId, 1),
        ProposalKind.DECISION,
        "확정 결정",
        true,
        null,
        null,
        null,
        emptyList(),
    )

    private fun knowledgeRelation() = ProjectKnowledgeRelation(
        DocsFixtures.KNOWLEDGE_RELATION_ID, KnowledgeReference(taskId, 1),
        KnowledgeReference(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID, 1), "CAUSES", "원인", 1,
        "저장된 관계", "전제가 유지될 때", true, emptyList(),
    )

    private fun knowledgeReferenceFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        fieldWithPath(prefix).description("승인 항목 참조; 원장 ID와 구분").docsField(JsonFieldType.OBJECT),
        fieldWithPath("$prefix.type").description("승인 참조 종류")
            .docsField(JsonFieldType.STRING, enumValues = listOf("APPROVED"), example = "APPROVED"),
        tsidField("$prefix.itemId", "승인 항목 ID", taskId),
        number("$prefix.revision", "기존 승인 항목 판", 1),
    )

    private fun knowledgeItemFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        *knowledgeReferenceFields("$prefix.reference"),
        fieldWithPath("$prefix.kind").description("승인 항목 종류")
            .docsField(JsonFieldType.STRING, enumValues = ProposalKind.entries.map { it.name }, example = "DECISION"),
        fieldWithPath("$prefix.content").description("승인 내용").docsField(JsonFieldType.STRING, example = "확정 결정"),
        bool("$prefix.current", "현재 유효 여부; 업무 상태와 별개", true),
        fieldWithPath("$prefix.taskStatus").description("할 일만 상태를 가지며 그 외는 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                enumValues = KnowledgeTaskStatus.entries.map { it.name },
                example = "OPEN",
            ),
        *assigneeFields("$prefix.assignee", "기존 규칙으로 해석한 할 일 담당; 그 외 null"),
        dueField("$prefix.due", "할 일 기한; 그 외 null"),
    )

    private fun knowledgeRelationFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        integer("$prefix.hop", "현재 요청 기준 도달 단계", 1),
        tsidField("$prefix.id", "승인 관계 ID", DocsFixtures.KNOWLEDGE_RELATION_ID),
        *knowledgeReferenceFields("$prefix.source"), *knowledgeReferenceFields("$prefix.target"),
        fieldWithPath("$prefix.kind").description("저장된 관계 종류")
            .docsField(JsonFieldType.STRING, example = "CAUSES"),
        fieldWithPath("$prefix.label").description("판정 당시 관계 이름")
            .docsField(JsonFieldType.STRING, example = "원인"),
        number("$prefix.definitionVersion", "기존 관계 정의 판", 1),
        fieldWithPath("$prefix.reason").description("판정 이유")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                example = "저장된 관계",
            ),
        fieldWithPath("$prefix.conditions").description("관계 조건")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                example = "전제가 유지될 때",
            ),
        bool("$prefix.current", "현재 유효한 관계", true),
    )

    private fun knowledgePageFields(prefix: String, exampleId: String): Array<FieldDescriptor> = arrayOf(
        fieldWithPath(prefix).description("다른 자료와 독립된 페이지").docsField(JsonFieldType.OBJECT),
        fieldWithPath("$prefix.items").description("이 페이지의 항목").docsField(JsonFieldType.ARRAY),
        bool("$prefix.hasMore", "이 자료의 다음 페이지가 있음", true),
        tsidField(
            "$prefix.nextAfterId",
            "이 자료의 다음 위치; 끝이면 null",
            exampleId,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
    )

    @Test
    fun `명제 직접 조회의 인용 역할과 화자 및 독립 페이지를 문서화한다`() {
        val citation = ProposalCitationRowProjection(
            taskId, 1, DocsFixtures.SEGMENT_ID, CitationRole.SUPPORTS, 1, "{}", 1, "원문 발언", 0, 1000,
            DocsFixtures.CITATION_ID,
        )
        val result = AgentProposalSource(
            rawProposal(),
            listOf(citation),
            mapOf(DocsFixtures.SEGMENT_ID to AgentSpeaker("S1", DocsFixtures.PARTICIPANT_ID, user, null, "발언자")),
            true,
            DocsFixtures.CITATION_ID,
            listOf(agendaHeader()),
            true,
            DocsFixtures.AGENDA_ID,
        )
        every { proposalSources(DocsFixtures.NOTE_ID, taskId, null, null, 1, null, 1) } returns result
        mockMvc.perform(
            read(proposalSourcePath, DocsFixtures.NOTE_ID, taskId)
                .queryParam("evidenceLimit", "1").queryParam("agendaLimit", "1"),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.citations[0].role").value("SUPPORTS"))
            .andDo(
                document(
                    identifier = "getAgentProposalSource_Success",
                    resourceDetails = agentReadResource(
                        sourceSummary,
                        sourceDescription,
                        "AgentProposalSourceResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*proposalSourcePaths()),
                        queryParameters(*proposalSourceParameters()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.proposal").description("선택한 원본 판").docsField(JsonFieldType.OBJECT),
                                *rawProposalFields("data.proposal"),
                                fieldWithPath("data.citations").description("선택한 판의 인용 페이지")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.citations[].citationId", "인용 ID", DocsFixtures.CITATION_ID),
                                tsidField("data.citations[].segmentId", "전사 ID", DocsFixtures.SEGMENT_ID),
                                fieldWithPath("data.citations[].role").description("인용 역할; 같은 줄의 역할도 구분")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = CitationRole.entries.map { it.name },
                                        example = "SUPPORTS",
                                    ),
                                number("data.citations[].sequence", "노트 안 전사 순번", 1),
                                fieldWithPath("data.citations[].text").description("원본 발언")
                                    .docsField(JsonFieldType.STRING, example = "원문 발언"),
                                number("data.citations[].startedAtMs", "회의 축 시작 ms", 0),
                                number("data.citations[].endedAtMs", "회의 축 끝 ms", 1000),
                                *agentSpeakerFields("data.citations[].speaker"),
                                bool("data.hasMoreEvidence", "선택한 판에 남은 인용이 있음", true),
                                tsidField(
                                    "data.nextCitationId",
                                    "다음 afterCitationId; 같은 revision 유지",
                                    DocsFixtures.CITATION_ID,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                                fieldWithPath("data.agendas").description("현재 소속 안건의 헤더 페이지")
                                    .docsField(JsonFieldType.ARRAY),
                                *agendaFields("data.agendas[]"),
                                bool("data.hasMoreAgendas", "남은 소속 안건이 있음", true),
                                tsidField(
                                    "data.nextAgendaId",
                                    "다음 afterAgendaId; 인용 위치와 독립",
                                    DocsFixtures.AGENDA_ID,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { proposalSources(DocsFixtures.NOTE_ID, taskId, null, null, 1, null, 1) }
    }

    @Test
    fun `노트에 없는 명제 판은 원본 없음으로 문서화한다`() {
        every { proposalSources(DocsFixtures.NOTE_ID, taskId, null, null, null, null, null) } throws
            AgentQueryItemNotFoundException()
        mockMvc.perform(read(proposalSourcePath, DocsFixtures.NOTE_ID, taskId))
            .andExpect(status().isNotFound).andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getAgentProposalSource_AgentQueryItemNotFoundException",
                    resourceDetails = agentReadResource(sourceSummary, sourceDescription, "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(*proposalSourcePaths()),
                        queryParameters(*proposalSourceParameters()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        verify(exactly = 1) { proposalSources(DocsFixtures.NOTE_ID, taskId, null, null, null, null, null) }
    }

    @Test
    fun `원본 관계의 목표 일치와 남은 frontier 위치를 문서화한다`() {
        val query = AgentProposalGraphQuery(
            listOf(taskId),
            targetProposalIds = setOf(DocsFixtures.OTHER_PROPOSAL_ID),
            stopOnTarget = false,
        )
        val event = RelationEvent.create(
            DocsFixtures.NOTE_ID,
            1,
            "docs-cycle",
            RelationEventDraft(
                RelationEventType.ASSERTED, RelationEventActor.AI,
                ProposalKey(taskId, 1), ProposalKey(DocsFixtures.OTHER_PROPOSAL_ID, 1),
                "CAUSES", 1, "원인", "저장된 관계", null,
            ),
        )
        every { proposalGraphs(DocsFixtures.NOTE_ID, query) } returns AgentProposalGraph(
            listOf(TraversedProposalRelation(1, ProposalRelationProjection(event, true))),
            listOf(rawProposal(), rawProposal(DocsFixtures.OTHER_PROPOSAL_ID)),
            setOf(DocsFixtures.OTHER_PROPOSAL_ID),
            1,
            KnowledgeTraversalStop.LIMIT,
            listOf(ProposalGraphContinuation(listOf(taskId), 1, 1, 0)),
            1,
        )
        mockMvc.perform(
            read(proposalGraphPath, DocsFixtures.NOTE_ID).queryParam("proposalIds", taskId)
                .queryParam("targetProposalIds", DocsFixtures.OTHER_PROPOSAL_ID).queryParam("stopOnTarget", "false"),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.matchedProposalIds[0]").value(DocsFixtures.OTHER_PROPOSAL_ID))
            .andDo(
                document(
                    identifier = "getAgentProposalRelations_Success",
                    resourceDetails = agentReadResource(graphSummary, graphDescription, "AgentProposalGraphResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "원본 노트", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            *(
                                readParameters() + traversalParameters() + listOf(
                                    parameterWithName("proposalIds").description("시작 명제 ID 배열; 최소 하나")
                                        .docsParameter(
                                            itemType = "string",
                                            itemPattern = DocsFixtures.TSID_PATTERN,
                                            itemExample = taskId,
                                            example = taskId,
                                        ),
                                    parameterWithName("targetProposalIds").description("결과로 고를 목표 ID; 중간 경로에는 미적용")
                                        .docsParameter(
                                            optional = true,
                                            itemType = "string",
                                            itemPattern = DocsFixtures.TSID_PATTERN,
                                            itemExample = DocsFixtures.OTHER_PROPOSAL_ID,
                                        ),
                                    parameterWithName("afterSequence").description("continuation의 afterSequence; 처음 0")
                                        .docsParameter(optional = true, minimum = 0, format = "int64", example = 0),
                                )
                                ).toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.relations").description("읽은 원장 관계와 경로 단계")
                                    .docsField(JsonFieldType.ARRAY),
                                integer("data.relations[].hop", "현재 요청 기준 도달 단계", 1),
                                number("data.relations[].sequence", "노트별 원장 순번; 내부 PK가 아님", 1),
                                *proposalReferenceFields("data.relations[].source"),
                                *proposalReferenceFields("data.relations[].target"),
                                fieldWithPath("data.relations[].kind").description("저장된 관계 종류")
                                    .docsField(JsonFieldType.STRING, example = "CAUSES"),
                                fieldWithPath("data.relations[].label").description("판정 당시 관계 이름")
                                    .docsField(JsonFieldType.STRING, example = "원인"),
                                number("data.relations[].definitionVersion", "기존 관계 정의 판", 1),
                                fieldWithPath("data.relations[].reason").description("판정 이유")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        example = "저장된 관계",
                                    ),
                                bool("data.relations[].current", "현재도 열린 관계인지 여부", true),
                                fieldWithPath("data.proposals").description("판정 당시 끝점 판; 현재 판과 구분")
                                    .docsField(JsonFieldType.ARRAY),
                                *rawProposalFields("data.proposals[]"),
                                fieldWithPath("data.matchedProposalIds").description("이번 페이지에서 확인한 목표 일치")
                                    .docsField(
                                        JsonFieldType.ARRAY,
                                        itemType = "string",
                                        itemPattern = DocsFixtures.TSID_PATTERN,
                                        itemExample = DocsFixtures.OTHER_PROPOSAL_ID,
                                    ),
                                *traversalCoverageFields(),
                                fieldWithPath("data.continuations").description("필요한 전체 범위 수집 시 모두 이어 읽음")
                                    .docsField(JsonFieldType.ARRAY),
                                fieldWithPath("data.continuations[].proposalIds").description("다음 요청의 시작 명제")
                                    .docsField(
                                        JsonFieldType.ARRAY,
                                        itemType = "string",
                                        itemPattern = DocsFixtures.TSID_PATTERN,
                                        itemExample = taskId,
                                    ),
                                number("data.continuations[].afterSequence", "다음 원장 위치", 1),
                                integer("data.continuations[].remainingHops", "다음 요청 hops", 1),
                                integer("data.continuations[].hopOffset", "현재 요청 기준 상대 단계; 누적해서 사용", 0),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { proposalGraphs(DocsFixtures.NOTE_ID, query) }
    }

    private fun proposalSourcePaths() = arrayOf(
        tsidParameter("noteId", "원본 노트", DocsFixtures.NOTE_ID),
        tsidParameter("proposalId", "알려진 명제", taskId),
    )

    private fun proposalSourceParameters() = (
        readParameters() + listOf(
            parameterWithName("revision").description("생략하면 최신 판; 인용 재개 시 선택한 판을 유지")
                .docsParameter(optional = true, minimum = 1, format = "int64", example = 1),
            tsidParameter("afterCitationId", "다음 인용 위치; revision 필수", DocsFixtures.CITATION_ID)
                .docsParameter(optional = true),
            parameterWithName("evidenceLimit").description("근거 페이지 수; evidence-page-size 이하")
                .docsParameter(optional = true, minimum = 1, format = "int32", example = 1),
            tsidParameter("afterAgendaId", "다음 소속 안건 위치", DocsFixtures.AGENDA_ID).docsParameter(optional = true),
            parameterWithName("agendaLimit").description("안건 헤더 페이지 수; max-limit 이하")
                .docsParameter(optional = true, minimum = 1, format = "int32", example = 1),
        )
        ).toTypedArray()

    private fun traversalParameters(): List<ParameterDescriptor> = listOf(
        parameterWithName("direction").description("경로 확장 방향; 기본 BOTH")
            .docsParameter(optional = true, enumValues = RelationDirection.entries.map { it.name }, example = "BOTH"),
        parameterWithName("kinds").description("통과할 관계 종류 배열; 생략하면 전체")
            .docsParameter(optional = true, itemType = "string", itemExample = "CAUSES"),
        parameterWithName("hops").description("요청 깊이; 기존 traversal 설정 이하, 기본 1")
            .docsParameter(optional = true, minimum = 1, format = "int32", example = 1),
        parameterWithName("limit").description("반환 관계 수; 목표 수와 별개. 기존 설정 상한 이하")
            .docsParameter(optional = true, minimum = 1, format = "int32", example = 12),
        parameterWithName("currentOnly").description("기본 true; false는 현재 관계와 과거 열림을 함께 읽음")
            .docsParameter(optional = true, enumValues = listOf("true", "false"), example = "true"),
        parameterWithName("targetKind").description("목표 항목 종류; 중간 경로 조건이 아님")
            .docsParameter(optional = true, enumValues = ProposalKind.entries.map { it.name }, example = "ACTION_ITEM"),
        parameterWithName("stopOnTarget").description("기본 true: 루트부터 첫 일치 frontier 종료. false: 예산까지 수집")
            .docsParameter(optional = true, enumValues = listOf("true", "false"), example = "true"),
    )

    private fun proposalReferenceFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        fieldWithPath(prefix).description("판정 당시 원본 명제 판").docsField(JsonFieldType.OBJECT),
        tsidField("$prefix.proposalId", "원본 ID", taskId),
        number("$prefix.revision", "판", 1),
    )

    private fun traversalCoverageFields(): Array<FieldDescriptor> = arrayOf(
        integer("data.reachedDepth", "현재 요청 기준 도달 깊이", 1),
        fieldWithPath("data.stopReason").description("부분 중단과 범위 소진을 구분")
            .docsField(
                JsonFieldType.STRING,
                enumValues = KnowledgeTraversalStop.entries.map { it.name },
                example = "LIMIT",
            ),
        bool("data.truncated", "이어 읽을 frontier가 남아 있음", true),
        integer("data.relationQueries", "관계 DAO 호출 수; 전체 SQL 수가 아님", 1),
    )

    private fun integer(path: String, description: String, example: Int) = fieldWithPath(path)
        .description(description).docsField(JsonFieldType.NUMBER, format = "int32", minimum = 0, example = example)

    @Test
    fun `명제 조건과 원본 판의 페이지 계약을 생성한다`() {
        val query = AgentProposalQuery(limit = 1)
        every { proposalPages(DocsFixtures.NOTE_ID, query) } returns
            AgentProposalPage(listOf(rawProposal()), ProposalKey(taskId, 1), true)
        mockMvc.perform(read(proposalPath, DocsFixtures.NOTE_ID).queryParam("limit", "1"))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.proposals[0].proposalId").value(taskId))
            .andDo(
                document(
                    identifier = "getAgentProposalPage_Success",
                    resourceDetails = agentReadResource(
                        proposalSummary,
                        proposalDescription,
                        "AgentProposalPageResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "원본 노트", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            *(
                                readParameters() + proposalFilterParameters() + listOf(
                                    tsidParameter("afterProposalId", "다음 nextProposalId", taskId)
                                        .docsParameter(optional = true),
                                    parameterWithName(
                                        "afterRevision",
                                    ).description("nextRevision; afterProposalId와 함께 지정")
                                        .docsParameter(optional = true, minimum = 1, format = "int64", example = 1),
                                )
                                ).toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.proposals").description("조건을 통과한 원본 판")
                                    .docsField(JsonFieldType.ARRAY),
                                *rawProposalFields("data.proposals[]"),
                                tsidField(
                                    "data.nextProposalId",
                                    "다음 원본 ID; 끝이면 null",
                                    taskId,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                                fieldWithPath("data.nextRevision").description("다음 원본 판; 끝이면 null")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        format = "int64",
                                        minimum = 1,
                                        example = 1,
                                    ),
                                bool("data.hasMore", "현재 조건의 다음 페이지가 있음", true),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { proposalPages(DocsFixtures.NOTE_ID, query) }
    }

    @Test
    fun `명제 후보의 ID 판 쌍과 AI 순위 및 묶음 소진을 문서화한다`() {
        val keys = listOf(ProposalKey(taskId, 1))
        every { proposalCandidates(DocsFixtures.NOTE_ID, keys, 0, AgentProposalQuery()) } returns
            AgentCandidates(listOf(rawProposal()), null, 1, true)
        mockMvc.perform(
            read(proposalCandidatePath, DocsFixtures.NOTE_ID)
                .queryParam("candidateIds", taskId).queryParam("candidateRevisions", "1"),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.proposals[0].revision").value(1))
            .andDo(
                document(
                    identifier = "getAgentProposalCandidates_Success",
                    resourceDetails = agentReadResource(
                        proposalCandidateSummary,
                        proposalCandidateDescription,
                        "AgentProposalCandidatesResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "원본 노트", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            *(
                                readParameters() + proposalFilterParameters() + candidateReferenceParameters()
                                ).toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.proposals").description("입력 순위를 유지한 원본 판")
                                    .docsField(JsonFieldType.ARRAY),
                                *rawProposalFields("data.proposals[]"),
                                *candidatePositionFields(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { proposalCandidates(DocsFixtures.NOTE_ID, keys, 0, AgentProposalQuery()) }
    }

    @Test
    fun `명제 후보의 ID 판 배열 길이가 다르면 조회 전에 거절한다`() {
        mockMvc.perform(read(proposalCandidatePath, DocsFixtures.NOTE_ID).queryParam("candidateIds", taskId))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "getAgentProposalCandidates_BadRequest",
                    resourceDetails = agentReadResource(
                        proposalCandidateSummary,
                        proposalCandidateDescription,
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "원본 노트", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            *(
                                readParameters() + proposalFilterParameters() + candidateReferenceParameters()
                                ).toTypedArray(),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        verify(exactly = 0) { proposalCandidates(any(), any(), any(), any()) }
    }

    private fun rawProposal(proposalId: String = taskId) =
        Proposal.first(proposalId, 1, ProposalKind.DECISION, "원본 결정", 1, "{}")

    private fun proposalFilterParameters(): List<ParameterDescriptor> = listOf(
        parameterWithName("currentOnly").description("기본 true; false는 현재 판과 지난 판을 함께 읽음")
            .docsParameter(optional = true, enumValues = listOf("true", "false"), example = "true"),
        parameterWithName("kind").description("명제 종류")
            .docsParameter(optional = true, enumValues = ProposalKind.entries.map { it.name }, example = "DECISION"),
        parameterWithName("status").description("명제 상태; 업무 상태와 별개")
            .docsParameter(optional = true, enumValues = ProposalStatus.entries.map { it.name }, example = "OPEN"),
        tsidParameter("agendaId", "현재 소속 안건; 철회된 명제는 제외", DocsFixtures.AGENDA_ID)
            .docsParameter(optional = true),
        parameterWithName("limit").description("agent-query 기본값과 상한을 따르는 반환 수")
            .docsParameter(optional = true, minimum = 1, format = "int32", example = 12),
    )

    private fun candidateReferenceParameters(): List<ParameterDescriptor> = listOf(
        parameterWithName("candidateIds").description("AI 순위의 ID 배열; 최대 크기는 agent-query 설정")
            .docsParameter(
                optional = true,
                itemType = "string",
                itemPattern = DocsFixtures.TSID_PATTERN,
                itemExample = taskId,
                example = taskId,
            ),
        parameterWithName("candidateRevisions").description("같은 순서의 기존 판 배열; 각 값은 1 이상")
            .docsParameter(optional = true, itemType = "integer", itemExample = 1, example = "1"),
        parameterWithName("afterCandidateIndex").description("처음 0; 같은 배열의 nextCandidateIndex로 재개")
            .docsParameter(optional = true, minimum = 0, format = "int32", example = 0),
    )

    private fun candidatePositionFields(): Array<FieldDescriptor> = arrayOf(
        fieldWithPath("data.nextCandidateIndex").description("다음 요청의 후보 배열 위치; 묶음 끝이면 null")
            .docsField(
                JsonFieldType.NUMBER,
                optional = true,
                nullable = true,
                contractRequired = true,
                format = "int32",
                minimum = 0,
                example = 1,
            ),
        fieldWithPath("data.examinedThroughCandidateIndex").description("lookahead를 포함할 수 있는 배타적 검사 경계")
            .docsField(JsonFieldType.NUMBER, format = "int32", minimum = 0, example = 1),
        bool("data.batchExhausted", "받은 후보 묶음만 소진; AI 검색 전체의 소진이 아님", true),
    )

    private fun rawProposalFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        tsidField("$prefix.proposalId", "원본 명제 ID", taskId),
        number("$prefix.revision", "원본 판", 1),
        fieldWithPath("$prefix.kind").description("명제 종류")
            .docsField(JsonFieldType.STRING, enumValues = ProposalKind.entries.map { it.name }, example = "DECISION"),
        fieldWithPath("$prefix.status").description("명제 상태")
            .docsField(JsonFieldType.STRING, enumValues = ProposalStatus.entries.map { it.name }, example = "OPEN"),
        fieldWithPath("$prefix.closeReason").description("닫힌 이유; 열린 명제는 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                enumValues = ProposalCloseReason.entries.map { it.name },
                example = "RETRACTED",
            ),
        fieldWithPath("$prefix.content").description("원본 내용")
            .docsField(JsonFieldType.STRING, example = "원본 결정"),
        number("$prefix.createdSequence", "처음 생긴 전사 순번", 1),
    )

    @Test
    fun `안건 헤더 페이지와 소속 역방향 조건의 계약을 생성한다`() {
        val page = AgentAgendaPage(listOf(agendaHeader()), DocsFixtures.AGENDA_ID, true)
        every { agendaPages(DocsFixtures.NOTE_ID, null, 1) } returns page
        mockMvc.perform(read(agendaPath, DocsFixtures.NOTE_ID).queryParam("limit", "1"))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.agendas[0].agendaId").value(DocsFixtures.AGENDA_ID))
            .andDo(
                document(
                    identifier = "getAgentAgendaPage_Success",
                    resourceDetails = agentReadResource(agendaSummary, agendaDescription, "AgentAgendaPageResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "대상 회의", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            *(
                                readParameters() + listOf(
                                    tsidParameter("afterAgendaId", "다음 nextAgendaId", DocsFixtures.AGENDA_ID)
                                        .docsParameter(optional = true),
                                    tsidParameter("proposalId", "이 원본 명제가 속한 안건", DocsFixtures.MEETING_ITEM_ID)
                                        .docsParameter(optional = true),
                                    parameterWithName("limit").description("agent-query 설정 이하의 반환 수")
                                        .docsParameter(format = "int32", optional = true, minimum = 1, example = 1),
                                )
                                ).toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.agendas").description("안건 헤더").docsField(JsonFieldType.ARRAY),
                                *agendaFields("data.agendas[]"),
                                tsidField(
                                    "data.nextAgendaId",
                                    "다음 afterAgendaId; 끝이면 null",
                                    DocsFixtures.AGENDA_ID,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                                bool("data.hasMore", "다음 안건이 있음", true),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { agendaPages(DocsFixtures.NOTE_ID, null, 1) }
    }

    @Test
    fun `알려진 안건의 직접 조회 계약을 생성한다`() {
        every { agendaPages(DocsFixtures.NOTE_ID, null, 1, agendaId = DocsFixtures.AGENDA_ID) } returns
            AgentAgendaPage(listOf(agendaHeader()), null, false)
        mockMvc.perform(read(knownAgendaPath, DocsFixtures.NOTE_ID, DocsFixtures.AGENDA_ID))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.title").value("배포 일정"))
            .andDo(
                document(
                    identifier = "getAgentAgenda_Success",
                    resourceDetails = agentReadResource(
                        knownAgendaSummary,
                        knownAgendaDescription,
                        "AgentAgendaResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*knownAgendaParameters()),
                        queryParameters(*readParameters().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*agendaFields("data")).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { agendaPages(DocsFixtures.NOTE_ID, null, 1, agendaId = DocsFixtures.AGENDA_ID) }
    }

    @Test
    fun `노트에 없는 안건은 원본 없음으로 문서화한다`() {
        every { agendaPages(DocsFixtures.NOTE_ID, null, 1, agendaId = DocsFixtures.AGENDA_ID) } throws
            AgentQueryItemNotFoundException()
        mockMvc.perform(read(knownAgendaPath, DocsFixtures.NOTE_ID, DocsFixtures.AGENDA_ID))
            .andExpect(status().isNotFound).andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getAgentAgenda_AgentQueryItemNotFoundException",
                    resourceDetails = agentReadResource(knownAgendaSummary, knownAgendaDescription, "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(*knownAgendaParameters()),
                        queryParameters(*readParameters().toTypedArray()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        verify(exactly = 1) { agendaPages(DocsFixtures.NOTE_ID, null, 1, agendaId = DocsFixtures.AGENDA_ID) }
    }

    private fun knownAgendaParameters() = arrayOf(
        tsidParameter("noteId", "대상 회의", DocsFixtures.NOTE_ID),
        tsidParameter("agendaId", "알려진 안건", DocsFixtures.AGENDA_ID),
    )

    private fun agendaHeader() = AgendaHeaderProjection(DocsFixtures.AGENDA_ID, "배포 일정", false, "배포 날짜를 정합니다")

    private fun agendaFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        tsidField("$prefix.agendaId", "안건 ID", DocsFixtures.AGENDA_ID),
        fieldWithPath("$prefix.title").description("안건 제목").docsField(JsonFieldType.STRING, example = "배포 일정"),
        bool("$prefix.completed", "안건 완료 여부", false),
        fieldWithPath("$prefix.summary").description("저장된 안건 요약; 없으면 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                example = "배포 날짜를 정합니다",
            ),
    )

    @Test
    fun `끝난 회의 헤더와 정렬 위치의 계약을 생성한다`() {
        every { meetingPages(DocsFixtures.PROJECT_ID, null, null, null, 1) } returns AgentMeetingPage(
            listOf(EndedMeetingHeader(DocsFixtures.NOTE_ID, "주간 회의", DocsFixtures.OCCURRED_AT)),
            DocsFixtures.OCCURRED_AT,
            DocsFixtures.NOTE_ID,
            true,
        )
        mockMvc.perform(read(meetingPath, DocsFixtures.PROJECT_ID).queryParam("limit", "1"))
            .andExpect(status().isOk).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.meetings[0].noteId").value(DocsFixtures.NOTE_ID))
            .andDo(
                document(
                    identifier = "getAgentMeetingPage_Success",
                    resourceDetails = agentReadResource(
                        meetingSummary,
                        meetingDescription,
                        "AgentMeetingPageResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("projectId", "대상 프로젝트", DocsFixtures.PROJECT_ID)),
                        queryParameters(
                            *(
                                readParameters() + listOf(
                                    parameterWithName("afterStartedAt").description("nextStartedAt; afterNoteId와 함께 사용")
                                        .docsParameter(
                                            optional = true,
                                            format = "date-time",
                                            example = DocsFixtures.OCCURRED_AT,
                                        ),
                                    tsidParameter(
                                        "afterNoteId",
                                        "nextNoteId",
                                        DocsFixtures.NOTE_ID,
                                    ).docsParameter(optional = true),
                                    parameterWithName("limit").description("기본값과 상한은 agent-query 설정")
                                        .docsParameter(format = "int32", optional = true, minimum = 1, example = 1),
                                )
                                ).toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *meetingHeaderFields("data.meetings"),
                                instantField("data.nextStartedAt", "다음 afterStartedAt; 끝이면 null", nullable = true),
                                tsidField(
                                    "data.nextNoteId",
                                    "다음 afterNoteId; 끝이면 null",
                                    DocsFixtures.NOTE_ID,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                                bool("data.hasMore", "같은 권한 범위에 다음 회의가 있음", true),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { meetingPages(DocsFixtures.PROJECT_ID, null, null, null, 1) }
    }

    @Test
    fun `회의 명제 연결과 안건 연결 및 callback 위치의 계약을 생성한다`() {
        val source = ProjectMeetingLinks.Endpoint(
            DocsFixtures.NOTE_ID,
            DocsFixtures.MEETING_ITEM_ID,
            2,
            ProposalKind.DECISION,
            "변경 결정",
        )
        val target = ProjectMeetingLinks.Endpoint(
            DocsFixtures.OTHER_NOTE_ID,
            DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID,
            1,
            ProposalKind.DECISION,
            "기존 결정",
        )
        every { meetingLinks(DocsFixtures.PROJECT_ID, DocsFixtures.NOTE_ID, null, AgentMeetingLinksQuery()) } returns
            AgentMeetingLinks(
                DocsFixtures.NOTE_ID, DocsFixtures.ANALYSIS_ID,
                listOf(
                    EndedMeetingHeader(DocsFixtures.NOTE_ID, "주간 회의", DocsFixtures.OCCURRED_AT),
                    EndedMeetingHeader(DocsFixtures.OTHER_NOTE_ID, "이전 회의", Instant.parse("2026-07-13T01:02:03Z")),
                ),
                listOf(
                    AgentMeetingLinks.MeetingLink(
                        0,
                        ProjectMeetingLinks.MeetingLink(
                            "SUPERSEDES",
                            "일정 변경",
                            listOf(1),
                            source,
                            target,
                        ),
                    ),
                ),
                listOf(
                    AgentMeetingLinks.AgendaLink(
                        1,
                        ProjectMeetingLinks.AgendaLink(
                            ProjectMeetingLinks.AgendaEnd(DocsFixtures.NOTE_ID, DocsFixtures.AGENDA_ID),
                            ProjectMeetingLinks.AgendaEnd(DocsFixtures.OTHER_NOTE_ID, DocsFixtures.OTHER_AGENDA_ID),
                        ),
                    ),
                ),
                3, null, null, 3, 2, true, KnowledgeTraversalStop.LIMIT,
                summaryRequestId = DocsFixtures.ANALYSIS_ID,
                conflicts = listOf(
                    AgentMeetingLinks.MeetingLink(
                        2,
                        ProjectMeetingLinks.MeetingLink("CONTRADICTS", "상충", emptyList(), source, target),
                    ),
                ),
            )
        mockMvc.perform(read(linksPath, DocsFixtures.PROJECT_ID, DocsFixtures.NOTE_ID))
            .andExpect(status().isOk).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.requestId").value(DocsFixtures.ANALYSIS_ID))
            .andExpect(jsonPath("$.data.stopReason").value("LIMIT"))
            .andDo(
                document(
                    identifier = "getAgentMeetingLinks_Success",
                    resourceDetails = agentReadResource(linksSummary, linksDescription, "AgentMeetingLinksResponse"),
                    snippets = arrayOf(
                        pathParameters(*meetingLinkPaths()),
                        queryParameters(*meetingLinkParameters()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.sourceNoteId", "출발 회의", DocsFixtures.NOTE_ID),
                                tsidField(
                                    "data.requestId",
                                    "선택한 기존 분석 요청; 성공분을 아직 못 찾았으면 null",
                                    DocsFixtures.ANALYSIS_ID,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                                tsidField(
                                    "data.summaryRequestId",
                                    "선택한 SUMMARY 원본; null은 선택 없음",
                                    DocsFixtures.ANALYSIS_ID,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                                fieldWithPath("data.phase").description("다음 요청에서 유지할 원본 탐색 단계").docsField(
                                    JsonFieldType.STRING,
                                    example = "LINKS",
                                    enumValues = MeetingLinkReadPhase.entries.map {
                                        it.name
                                    },
                                ),
                                *meetingHeaderFields("data.notes"),
                                fieldWithPath("data.meetingLinks")
                                    .description("선택한 명제 연결")
                                    .docsField(JsonFieldType.ARRAY),
                                number("data.meetingLinks[].index", "callback 안 연결 위치", 0),
                                fieldWithPath("data.meetingLinks[].link")
                                    .description("저장된 연결")
                                    .docsField(JsonFieldType.OBJECT),
                                fieldWithPath("data.meetingLinks[].link.kind")
                                    .description("원본 관계 종류")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "SUPERSEDES",
                                    ),
                                fieldWithPath("data.meetingLinks[].link.reason")
                                    .description("저장된 이유")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "일정 변경",
                                    ),
                                fieldWithPath("data.meetingLinks[].link.evidenceSequences")
                                    .description("출발 회의의 전사 순번")
                                    .docsField(JsonFieldType.ARRAY, itemType = "integer", itemExample = 1),
                                *meetingEndpointFields("data.meetingLinks[].link.source"),
                                *meetingEndpointFields("data.meetingLinks[].link.target"),
                                fieldWithPath("data.conflicts")
                                    .description("선택한 충돌 연결")
                                    .docsField(JsonFieldType.ARRAY),
                                number("data.conflicts[].index", "callback 안 연결 위치", 0),
                                fieldWithPath("data.conflicts[].link")
                                    .description("저장된 연결")
                                    .docsField(JsonFieldType.OBJECT),
                                fieldWithPath("data.conflicts[].link.kind")
                                    .description("원본 관계 종류")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "SUPERSEDES",
                                    ),
                                fieldWithPath("data.conflicts[].link.reason")
                                    .description("저장된 이유")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "일정 변경",
                                    ),
                                fieldWithPath("data.conflicts[].link.evidenceSequences")
                                    .description("출발 회의의 전사 순번")
                                    .docsField(JsonFieldType.ARRAY, itemType = "integer", itemExample = 1),
                                *meetingEndpointFields("data.conflicts[].link.source"),
                                *meetingEndpointFields("data.conflicts[].link.target"),
                                fieldWithPath("data.agendaLinks")
                                    .description("선택한 안건 연결")
                                    .docsField(JsonFieldType.ARRAY),
                                number("data.agendaLinks[].index", "meetingLinks 수를 더한 callback 안 위치", 1),
                                fieldWithPath("data.agendaLinks[].link")
                                    .description("저장된 안건 연결")
                                    .docsField(JsonFieldType.OBJECT),
                                *agendaEndFields("data.agendaLinks[].link.source"),
                                *agendaEndFields("data.agendaLinks[].link.target"),
                                fieldWithPath("data.nextLinkIndex")
                                    .description("같은 requestId의 다음 afterLinkIndex; 끝이면 null")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        format = "int32",
                                        example = 3,
                                    ),
                                fieldWithPath("data.nextBeforeCreatedAt")
                                    .description("callback 예산 소진 시 다음 beforeCreatedAt")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        format = "date-time",
                                        example = DocsFixtures.OCCURRED_AT.toString(),
                                    ),
                                tsidField(
                                    "data.nextBeforeRequestId",
                                    "callback 예산 소진 시 다음 beforeRequestId",
                                    DocsFixtures.ANALYSIS_ID,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                                number("data.inspectedLinks", "이번 요청에서 검사한 원본 연결 수", 3),
                                number("data.callbackQueries", "callback 조회 횟수; 전체 SQL 수가 아님", 1),
                                bool("data.hasMore", "출발 회의에서 미확인 범위가 남음", true),
                                fieldWithPath("data.stopReason").description("부분 조회와 해당 출발 회의 소진을 구분")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = KnowledgeTraversalStop.entries.map { it.name },
                                        example = "LIMIT",
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) {
            meetingLinks(
                DocsFixtures.PROJECT_ID,
                DocsFixtures.NOTE_ID,
                null,
                AgentMeetingLinksQuery(),
            )
        }
    }

    @Test
    fun `분석 요청 없이 연결 중간 위치를 지정하면 요청 오류를 문서화한다`() {
        val query = AgentMeetingLinksQuery(afterLinkIndex = 1)
        every {
            meetingLinks(
                DocsFixtures.PROJECT_ID,
                DocsFixtures.NOTE_ID,
                null,
                query,
            )
        } throws AgentQueryInvalidException()
        mockMvc.perform(
            read(
                linksPath,
                DocsFixtures.PROJECT_ID,
                DocsFixtures.NOTE_ID,
            ).queryParam(
                "afterLinkIndex",
                "1",
            ),
        )
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "getAgentMeetingLinks_AgentQueryInvalidException",
                    resourceDetails = agentReadResource(linksSummary, linksDescription, "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(*meetingLinkPaths()),
                        queryParameters(*meetingLinkParameters()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        verify(exactly = 1) { meetingLinks(DocsFixtures.PROJECT_ID, DocsFixtures.NOTE_ID, null, query) }
    }
    private fun meetingLinkPaths() = arrayOf(
        tsidParameter("projectId", "대상 프로젝트", DocsFixtures.PROJECT_ID),
        tsidParameter("sourceNoteId", "출발 회의; 이 회의의 outgoing 연결만 읽음", DocsFixtures.NOTE_ID),
    )
    private fun meetingLinkParameters() = (
        readParameters() + listOf(
            tsidParameter(
                "requestId",
                "성공 응답의 기존 분석 요청; nextLinkIndex와 유지",
                DocsFixtures.ANALYSIS_ID,
            ).docsParameter(optional = true),
            tsidParameter(
                "summaryRequestId",
                "처음 선택한 SUMMARY 요청 ID; 이어 읽기에서는 null도 그대로 유지",
                DocsFixtures.ANALYSIS_ID,
            ).docsParameter(optional = true),
            parameterWithName("phase").description("처음 RELATIONS; 응답의 phase를 다음 요청에 유지").docsParameter(
                optional = true,
                example = "RELATIONS",
                enumValues = MeetingLinkReadPhase.entries.map {
                    it.name
                },
            ),
            parameterWithName("afterLinkIndex").description("처음 0; 양수이면 선택한 원본 ID 필요")
                .docsParameter(format = "int32", optional = true, minimum = 0, example = 0),
            parameterWithName("beforeCreatedAt").description("callback 예산 소진 후 받은 위치; beforeRequestId와 함께 사용")
                .docsParameter(optional = true, format = "date-time", example = DocsFixtures.OCCURRED_AT),
            tsidParameter(
                "beforeRequestId",
                "현재 phase의 callback 위치; SUMMARY 단계에서는 선택한 requestId도 유지",
                DocsFixtures.ANALYSIS_ID,
            )
                .docsParameter(optional = true),
            parameterWithName("limit").description("명제·안건 연결을 합친 반환 한도; agent-query 설정 이하")
                .docsParameter(format = "int32", optional = true, minimum = 1, example = 12),
        )
        ).toTypedArray()
    private fun meetingHeaderFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        fieldWithPath(prefix).description("선택한 회의의 헤더; 안건 소속 전체를 싣지 않음").docsField(JsonFieldType.ARRAY),
        tsidField("$prefix[].noteId", "회의 ID", DocsFixtures.NOTE_ID),
        fieldWithPath("$prefix[].title").description("회의 제목").docsField(JsonFieldType.STRING, example = "주간 회의"),
        instantField("$prefix[].startedAt", "기존 노트 목록의 시작 정렬 시각"),
    )
    private fun meetingEndpointFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        fieldWithPath(prefix).description("callback이 선택한 정확한 명제 또는 승인 항목 판").docsField(JsonFieldType.OBJECT),
        tsidField(
            "$prefix.noteId",
            "원본 회의; 승인 끝점은 null",
            DocsFixtures.NOTE_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
        tsidField(
            "$prefix.proposalId",
            "원본 명제; 승인 끝점은 null",
            DocsFixtures.MEETING_ITEM_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
        fieldWithPath(
            "$prefix.type",
        ).description(
            "승인 끝점은 APPROVED, 원본은 null",
        ).docsField(
            JsonFieldType.STRING,
            optional = true,
            nullable = true,
            contractRequired = true,
            example = "APPROVED",
        ),
        tsidField(
            "$prefix.itemId",
            "승인 끝점 항목; 원본은 null",
            DocsFixtures.MEETING_ITEM_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
        number("$prefix.revision", "관계가 선택한 판", 1),
        fieldWithPath("$prefix.proposalKind").description("명제 종류")
            .docsField(JsonFieldType.STRING, enumValues = ProposalKind.entries.map { it.name }, example = "DECISION"),
        fieldWithPath("$prefix.content").description("선택한 판의 원문").docsField(JsonFieldType.STRING, example = "결정 원문"),
    )
    private fun agendaEndFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        fieldWithPath(prefix).description("안건 끝점; 본문은 안건 ID로 별도 조회").docsField(JsonFieldType.OBJECT),
        tsidField("$prefix.noteId", "회의 ID", DocsFixtures.NOTE_ID),
        tsidField("$prefix.agendaId", "안건 ID", DocsFixtures.AGENDA_ID),
    )

    @Test
    fun `조건별 할 일 페이지 계약을 생성한다`() {
        every { taskPage(user, workspace, filter, null, 1, null) } returns WorkspaceTaskPage(
            listOf(task()),
            2,
            TaskStatusCounts(2, 0, 0),
            true,
            com.heymoa.project.application.dto.WorkspaceTaskCursor(null, taskId),
        )
        read("/internal/v2/workspaces/{workspaceId}/query/tasks", workspace).queryParam("limit", "1")
            .let { mockMvc.perform(it) }
            .andExpect(status().isOk).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.tasks[0].taskId").value(taskId))
            .andDo(
                document(
                    identifier = "getAgentTaskPage_Success",
                    resourceDetails = agentReadResource(
                        taskSummary,
                        taskDescription,
                        "WorkspaceTaskListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("workspaceId", "대화 워크스페이스", workspace)),
                        queryParameters(
                            *(
                                filterParameters() + listOf(
                                    parameterWithName("afterTaskId")
                                        .description("이 ID의 정렬 위치 뒤; nextTaskId 사용")
                                        .docsParameter(
                                            optional = true,
                                            example = taskId,
                                        ),
                                    parameterWithName("afterDue")
                                        .description("nextDue; 기한 없는 커서는 생략. afterTaskId 없이 보내면 거절")
                                        .docsParameter(
                                            optional = true,
                                            format = "date",
                                            example = "2026-09-18",
                                        ),
                                )
                                ).toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *taskFields(),
                                number("data.totalCount", "카드 범위와 조건 안의 전체 수", 2),
                                fieldWithPath("data.counts")
                                    .description("상태 조건만 뺀 같은 범위의 수")
                                    .docsField(JsonFieldType.OBJECT),
                                number(
                                    "data.counts.open",
                                    "미완료 수",
                                    2,
                                ),
                                number(
                                    "data.counts.completed",
                                    "완료 수",
                                    0,
                                ),
                                number(
                                    "data.counts.cancelled",
                                    "취소 수",
                                    0,
                                ),
                                bool("data.hasMore", "이어 읽을 자료가 있음", true),
                                dueField("data.nextDue", "다음 afterDue; 기한 없으면 null"),
                                tsidField(
                                    "data.nextTaskId",
                                    "다음 afterTaskId; 끝이면 null",
                                    taskId,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { taskPage(user, workspace, filter, null, 1, null) }
    }

    @Test
    fun `AI 후보 순서와 이어 읽기 위치 계약을 생성한다`() {
        every { candidates(user, workspace, filter, null, listOf(taskId), 0, null) } returns
            AgentCandidates(listOf(task()), null, 1, true)
        mockMvc.perform(
            read("/internal/v2/workspaces/{workspaceId}/query/task-candidates", workspace)
                .queryParam("candidateIds", taskId),
        )
            .andExpect(status().isOk).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.tasks[0].taskId").value(taskId))
            .andDo(
                document(
                    identifier = "getAgentTaskCandidates_Success",
                    resourceDetails = agentReadResource(
                        candidateSummary,
                        candidateDescription,
                        "AgentTaskCandidatesResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("workspaceId", "대화 워크스페이스", workspace)),
                        queryParameters(
                            *(
                                filterParameters() + listOf(
                                    parameterWithName("candidateIds")
                                        .description("AI 순위 순으로 반복하는 중복 없는 할 일 ID 배열. 상한은 agent-query.max-candidates")
                                        .docsParameter(
                                            itemType = "string",
                                            itemPattern = DocsFixtures.TSID_PATTERN,
                                            itemExample = taskId,
                                            example = taskId,
                                        ),
                                    parameterWithName("afterCandidateIndex")
                                        .description("처음은 0. 같은 후보 배열의 nextCandidateIndex; 순위를 재계산했으면 처음부터")
                                        .docsParameter(
                                            format = "int32",
                                            optional = true,
                                            minimum = 0,
                                            example = 0,
                                        ),
                                )
                                ).toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *taskFields(),
                                fieldWithPath("data.nextCandidateIndex")
                                    .description("다음 요청에서 검사할 0 기반 위치. 끝이면 null")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        example = 1,
                                    ),
                                number(
                                    "data.examinedThroughCandidateIndex",
                                    "판정을 마친 후보 위치의 다음 인덱스. 다음 결과 확인용 한 건을 포함할 수 있음",
                                    1,
                                ),
                                bool("data.batchExhausted", "받은 후보 묶음 소진; 검색 전체의 소진이 아님", true),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { candidates(user, workspace, filter, null, listOf(taskId), 0, null) }
    }

    @Test
    fun `끝 순번이 고정된 전사 페이지 계약을 생성한다`() {
        every { transcript(DocsFixtures.NOTE_ID, 0, null, 1) } returns AgentTranscriptPage(
            listOf(
                InternalTranscriptSegmentProjection(
                    DocsFixtures.SEGMENT_ID,
                    1,
                    "회의 원문",
                    0,
                    1000,
                    Instant.parse("2026-09-01T00:00:00Z"),
                    "S1",
                ),
            ),
            3,
            1,
            true,
            false,
            mapOf(DocsFixtures.SEGMENT_ID to AgentSpeaker("S1", DocsFixtures.PARTICIPANT_ID, user, null, "발언자")),
        )
        mockMvc.perform(read(transcriptPath, DocsFixtures.NOTE_ID).queryParam("limit", "1"))
            .andExpect(status().isOk).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.throughSequence").value(3))
            .andDo(
                document(
                    identifier = "getAgentTranscriptPage_Success",
                    resourceDetails = agentReadResource(
                        transcriptSummary,
                        transcriptDescription,
                        "AgentTranscriptPageResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "읽을 노트", DocsFixtures.NOTE_ID)),
                        queryParameters(*transcriptParameters()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.segments")
                                    .description("원본 전사; 순번 오름차순")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.segments[].segmentId", "전사 ID", DocsFixtures.SEGMENT_ID),
                                number("data.segments[].sequence", "전사 순번", 1),
                                fieldWithPath("data.segments[].text")
                                    .description("원문")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "회의 원문",
                                    ),
                                number(
                                    "data.segments[].startedAtMs",
                                    "회의 축 시작 ms",
                                    0,
                                ),
                                number(
                                    "data.segments[].endedAtMs",
                                    "회의 축 끝 ms",
                                    1000,
                                ),
                                instantField("data.segments[].finalizedAt", "확정 시각"),
                                fieldWithPath("data.segments[].speakerLabel")
                                    .description("원본 화자 라벨; 미지정이면 null")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        example = "speaker_0",
                                    ),
                                *agentSpeakerFields("data.segments[].speaker"),
                                number("data.throughSequence", "처음 읽을 때의 끝 순번. 다음 요청에 유지", 3),
                                fieldWithPath("data.nextAfterSequence")
                                    .description("다음 시작 위치; 끝이면 null")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        format = "int64",
                                        example = 1,
                                    ),
                                bool(
                                    "data.hasMore",
                                    "고정 상한 안에 다음 페이지가 있음",
                                    true,
                                ),
                                bool(
                                    "data.meetingEnded",
                                    "현재 회의 종료 여부",
                                    false,
                                ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { transcript(DocsFixtures.NOTE_ID, 0, null, 1) }
    }

    @Test
    fun `전사 한도나 경계가 잘못되면 기존 오류로 응답한다`() {
        every { transcript(DocsFixtures.NOTE_ID, 0, null, 0) } throws AgentQueryInvalidException()
        mockMvc.perform(read(transcriptPath, DocsFixtures.NOTE_ID).queryParam("limit", "0"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "getAgentTranscriptPage_AgentQueryInvalidException",
                    resourceDetails = agentReadResource(
                        transcriptSummary,
                        transcriptDescription,
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter(
                                "noteId",
                                "읽을 노트",
                                DocsFixtures.NOTE_ID,
                            ),
                        ),
                        queryParameters(*transcriptParameters()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        verify(exactly = 1) { transcript(DocsFixtures.NOTE_ID, 0, null, 0) }
    }

    @Test
    fun `없는 전사 원본은 노트 오류로 응답한다`() {
        every { transcript(DocsFixtures.NOTE_ID, 0, null, null) } throws NoteNotFoundException()
        mockMvc.perform(read(transcriptPath, DocsFixtures.NOTE_ID))
            .andExpect(status().isNotFound).andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getAgentTranscriptPage_NoteNotFoundException",
                    resourceDetails = agentReadResource(
                        transcriptSummary,
                        transcriptDescription,
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter(
                                "noteId",
                                "읽을 노트",
                                DocsFixtures.NOTE_ID,
                            ),
                        ),
                        queryParameters(*transcriptParameters()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }
    private fun read(path: String, vararg ids: String) = get(
        path,
        *ids,
    ).header(
        AGENT_TOKEN_HEADER,
        AGENT_TOKEN,
    )
        .queryParam("requestedBy", user).queryParam("turnId", turn).accept(MediaType.APPLICATION_JSON)
    private fun readParameters() = listOf(
        tsidParameter("requestedBy", "턴 소유자", user),
        tsidParameter("turnId", "살아 있는 턴", turn),
    )
    private fun filterParameters(): List<ParameterDescriptor> = readParameters() + listOf(
        tsidParameter("projectId", "이 프로젝트만", DocsFixtures.PROJECT_ID).docsParameter(optional = true),
        parameterWithName("status")
            .description("할 일 상태")
            .docsParameter(
                optional = true,
                enumValues = KnowledgeTaskStatus.entries.map { it.name },
                example = "OPEN",
            ),
        parameterWithName("assignee")
            .description("none·me·계정 ID; 기존 화자 지정 해석 포함")
            .docsParameter(
                optional = true,
                example = "me",
            ),
        parameterWithName("dueBefore")
            .description("이 날짜보다 앞선 기한")
            .docsParameter(
                optional = true,
                format = "date",
                example = "2026-09-18",
            ),
        parameterWithName("dueMissing")
            .description("기한 없는 것만; 기본 false")
            .docsParameter(
                enumValues = listOf("true", "false"),
                optional = true,
                example = "false",
            ),
        parameterWithName("overdue")
            .description("미완료이며 오늘 이전 기한; 기본 false")
            .docsParameter(
                enumValues = listOf("true", "false"),
                optional = true,
                example = "false",
            ),
        parameterWithName("limit")
            .description("반환 수. agent-query.default-limit과 max-limit 사용")
            .docsParameter(
                format = "int32",
                optional = true,
                minimum = 1,
                example = 1,
            ),
    )
    private fun transcriptParameters() = (
        readParameters() + listOf(
            parameterWithName("afterSequence")
                .description("이 순번 뒤; 처음은 0. 양수이면 throughSequence 필수")
                .docsParameter(
                    format = "int64",
                    optional = true,
                    minimum = 0,
                    example = 0,
                ),
            parameterWithName("throughSequence")
                .description("처음은 생략하여 현재 끝을 선택. 이후 응답 값을 그대로 유지")
                .docsParameter(
                    format = "int64",
                    optional = true,
                    minimum = 0,
                    example = 3,
                ),
            parameterWithName("limit")
                .description("전사 페이지 크기. agent-query.transcript-page-size 이하")
                .docsParameter(
                    format = "int32",
                    optional = true,
                    minimum = 1,
                    example = 1,
                ),
        )
        ).toTypedArray()
    private fun taskFields() = arrayOf(
        fieldWithPath("data.tasks").description("범위와 조건을 통과한 할 일").docsField(JsonFieldType.ARRAY),
        tsidField(
            "data.tasks[].taskId",
            "할 일 ID",
            taskId,
        ),
        tsidField(
            "data.tasks[].projectId",
            "프로젝트 ID",
            DocsFixtures.PROJECT_ID,
        ),
        fieldWithPath("data.tasks[].projectName")
            .description("프로젝트 이름")
            .docsField(
                JsonFieldType.STRING,
                example = DocsFixtures.PROJECT_NAME,
            ),
        number("data.tasks[].revision", "원래 존재하는 할 일 판", 1),
        fieldWithPath("data.tasks[].content")
            .description("원문")
            .docsField(
                JsonFieldType.STRING,
                example = "할 일 원문",
            ),
        fieldWithPath("data.tasks[].taskStatus")
            .description("할 일 상태")
            .docsField(
                JsonFieldType.STRING,
                enumValues = KnowledgeTaskStatus.entries.map { it.name },
                example = "OPEN",
            ),
        *assigneeFields("data.tasks[].assignee", "기존 규칙으로 해석한 담당자"), dueField("data.tasks[].due"),
        *externalAgentChangeFields("data.tasks[].externalAgentChange"),
    )
    private fun number(path: String, description: String, example: Int) = fieldWithPath(path)
        .description(description)
        .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 0, example = example)
    private fun bool(path: String, description: String, example: Boolean) = fieldWithPath(path)
        .description(description)
        .docsField(JsonFieldType.BOOLEAN, example = example)
    private fun task() = ProjectTaskResult(
        taskId,
        DocsFixtures.PROJECT_ID,
        DocsFixtures.PROJECT_NAME,
        1,
        "할 일 원문",
        KnowledgeTaskStatus.OPEN,
        null,
        null,
    )
    private val transcriptPath = "/internal/v2/notes/{noteId}/query/transcript"
}
