package com.heymoa.agentcontext.presentation.api

import com.heymoa.agentchat.application.AgentScopeHandler
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.presentation.api.AgentApi
import com.heymoa.agentchat.presentation.api.AgentRead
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
import com.heymoa.agentcontext.application.dto.AgentKnowledgeCandidatesQuery
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.agentcontext.presentation.api.dto.AgentAgendaPageResponse
import com.heymoa.agentcontext.presentation.api.dto.AgentCandidateRefsRequest
import com.heymoa.agentcontext.presentation.api.dto.AgentKnowledgeCandidatesResponse
import com.heymoa.agentcontext.presentation.api.dto.AgentKnowledgePageResponse
import com.heymoa.agentcontext.presentation.api.dto.AgentKnowledgeQueryRequest
import com.heymoa.agentcontext.presentation.api.dto.AgentKnowledgeRelationsResponse
import com.heymoa.agentcontext.presentation.api.dto.AgentKnowledgeSourceRequest
import com.heymoa.agentcontext.presentation.api.dto.AgentKnowledgeSourceResponse
import com.heymoa.agentcontext.presentation.api.dto.AgentMeetingLinksRequest
import com.heymoa.agentcontext.presentation.api.dto.AgentMeetingLinksResponse
import com.heymoa.agentcontext.presentation.api.dto.AgentMeetingPageResponse
import com.heymoa.agentcontext.presentation.api.dto.AgentProposalCandidatesResponse
import com.heymoa.agentcontext.presentation.api.dto.AgentProposalFilterRequest
import com.heymoa.agentcontext.presentation.api.dto.AgentProposalGraphRequest
import com.heymoa.agentcontext.presentation.api.dto.AgentProposalGraphResponse
import com.heymoa.agentcontext.presentation.api.dto.AgentProposalPageResponse
import com.heymoa.agentcontext.presentation.api.dto.AgentProposalSourceResponse
import com.heymoa.agentcontext.presentation.api.dto.AgentTaskCandidatesResponse
import com.heymoa.agentcontext.presentation.api.dto.AgentTaskFilterRequest
import com.heymoa.agentcontext.presentation.api.dto.AgentTranscriptPageResponse
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.project.application.dto.WorkspaceTaskCursor
import com.heymoa.project.presentation.api.dto.WorkspaceTaskListResponse
import com.heymoa.shared.domain.ProposalKind
import jakarta.validation.Valid
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant
import java.time.LocalDate

@AgentApi
@RestController
class InternalAgentQueryController(
    private val meetingPage: GetAgentMeetingPageService,
    private val meetingLinks: GetAgentMeetingLinksService,
    private val knowledgePage: GetAgentKnowledgePageService,
    private val knowledgeCandidates: GetAgentKnowledgeCandidatesService,
    private val proposalCandidates: GetAgentProposalCandidatesService,
    private val knowledgeSource: GetAgentKnowledgeSourceService,
    private val proposalSource: GetAgentProposalSourceService,
    private val proposalRelations: ExpandAgentProposalRelationsService,
    private val knowledgeRelations: GetAgentKnowledgeRelationsService,
    private val agendaPage: GetAgentAgendaPageService,
    private val proposalPage: GetAgentProposalPageService,
    private val taskPage: GetAgentTaskPageService,
    private val taskCandidates: GetAgentTaskCandidatesService,
    private val transcriptPage: GetAgentTranscriptPageService,
    private val scope: AgentScopeHandler,
) {
    @AgentRead(scope = AgentScopeTarget.PROJECT, scopeVariable = "projectId")
    @GetMapping("/internal/v2/projects/{projectId}/query/meetings")
    fun meetings(
        @PathVariable projectId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) afterStartedAt: Instant?,
        @RequestParam(required = false) afterNoteId: String?,
        @RequestParam(required = false) limit: Int?,
    ): ResponseEntity<AppResponse<AgentMeetingPageResponse>> {
        val result = meetingPage(projectId, readableNotes(projectId, turnId), afterStartedAt, afterNoteId, limit)
        return ResponseEntity.ok(AppResponse.success(AgentMeetingPageResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.PROJECT, scopeVariable = "projectId")
    @GetMapping("/internal/v2/projects/{projectId}/query/meetings/{sourceNoteId}/links")
    fun meetingLinks(
        @PathVariable projectId: String,
        @PathVariable sourceNoteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @Valid @ModelAttribute query: AgentMeetingLinksRequest,
    ): ResponseEntity<AppResponse<AgentMeetingLinksResponse>> {
        val result = meetingLinks(projectId, sourceNoteId, readableNotes(projectId, turnId), query.toQuery())
        return ResponseEntity.ok(AppResponse.success(AgentMeetingLinksResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.WORKSPACE, scopeVariable = "workspaceId")
    @GetMapping("/internal/v2/workspaces/{workspaceId}/query/tasks")
    fun tasks(
        @PathVariable workspaceId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @Valid @ModelAttribute filter: AgentTaskFilterRequest,
        @RequestParam(required = false) limit: Int?,
        @RequestParam(required = false) afterTaskId: String?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) afterDue: LocalDate?,
    ): ResponseEntity<AppResponse<WorkspaceTaskListResponse>> {
        if (afterDue != null && afterTaskId == null) throw AgentQueryInvalidException()
        val after = afterTaskId?.let { WorkspaceTaskCursor(afterDue, it) }
        val result = taskPage(requestedBy, workspaceId, filter.toQuery(), scope.visibleProjects(turnId), limit, after)
        return ResponseEntity.ok(AppResponse.success(WorkspaceTaskListResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.WORKSPACE, scopeVariable = "workspaceId")
    @GetMapping("/internal/v2/workspaces/{workspaceId}/query/task-candidates")
    fun candidates(
        @PathVariable workspaceId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @Valid @ModelAttribute filter: AgentTaskFilterRequest,
        @RequestParam candidateIds: List<String>,
        @RequestParam(defaultValue = "0") afterCandidateIndex: Int,
        @RequestParam(required = false) limit: Int?,
    ): ResponseEntity<AppResponse<AgentTaskCandidatesResponse>> {
        val result = taskCandidates(
            requestedBy,
            workspaceId,
            filter.toQuery(),
            scope.visibleProjects(turnId),
            candidateIds,
            afterCandidateIndex,
            limit,
        )
        return ResponseEntity.ok(AppResponse.success(AgentTaskCandidatesResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.PROJECT, scopeVariable = "projectId")
    @GetMapping("/internal/v2/projects/{projectId}/query/knowledge")
    fun knowledge(
        @PathVariable projectId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @RequestParam(required = false) approvalVersion: Long?,
        @RequestParam(required = false) afterItemId: String?,
        @RequestParam(required = false) limit: Int?,
        @RequestParam(defaultValue = "true") currentOnly: Boolean,
        @RequestParam(required = false) kind: ProposalKind?,
    ): ResponseEntity<AppResponse<AgentKnowledgePageResponse>> {
        val result =
            knowledgePage(
                projectId,
                readableNotes(projectId, turnId),
                approvalVersion,
                afterItemId,
                limit,
                currentOnly,
                kind,
            )
        return ResponseEntity.ok(AppResponse.success(AgentKnowledgePageResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.PROJECT, scopeVariable = "projectId")
    @GetMapping("/internal/v2/projects/{projectId}/query/knowledge-candidates")
    fun knowledgeCandidates(
        @PathVariable projectId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @Valid @ModelAttribute candidates: AgentCandidateRefsRequest,
        @Valid @ModelAttribute filter: AgentTaskFilterRequest,
        @RequestParam(required = false) approvalVersion: Long?,
        @RequestParam(required = false) limit: Int?,
        @RequestParam(defaultValue = "true") currentOnly: Boolean,
        @RequestParam(required = false) kind: ProposalKind?,
    ): ResponseEntity<AppResponse<AgentKnowledgeCandidatesResponse>> {
        val hasTaskFilter =
            filter.status != null || filter.assignee != null || filter.dueBefore != null || filter.dueMissing ||
                filter.overdue
        val query = AgentKnowledgeCandidatesQuery(
            candidates.knowledgeReferences(),
            candidates.afterCandidateIndex,
            limit,
            currentOnly,
            kind,
            approvalVersion,
            if (hasTaskFilter) filter.copy(projectId = null).toQuery() else null,
        )
        val result = knowledgeCandidates(requestedBy, projectId, readableNotes(projectId, turnId), query)
        return ResponseEntity.ok(AppResponse.success(AgentKnowledgeCandidatesResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.PROJECT, scopeVariable = "projectId")
    @GetMapping("/internal/v2/projects/{projectId}/query/knowledge/{itemId}")
    fun knowledgeSource(
        @PathVariable projectId: String,
        @PathVariable itemId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @Valid @ModelAttribute query: AgentKnowledgeSourceRequest,
    ): ResponseEntity<AppResponse<AgentKnowledgeSourceResponse>> {
        val result = knowledgeSource(projectId, itemId, readableNotes(projectId, turnId), query.toQuery())
        return ResponseEntity.ok(AppResponse.success(AgentKnowledgeSourceResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.PROJECT, scopeVariable = "projectId")
    @GetMapping("/internal/v2/projects/{projectId}/query/knowledge-relations")
    fun knowledgeRelations(
        @PathVariable projectId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @Valid @ModelAttribute query: AgentKnowledgeQueryRequest,
    ): ResponseEntity<AppResponse<AgentKnowledgeRelationsResponse>> {
        val result = knowledgeRelations(requestedBy, projectId, readableNotes(projectId, turnId), query.toQuery())
        return ResponseEntity.ok(AppResponse.success(AgentKnowledgeRelationsResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v2/notes/{noteId}/query/agendas/{agendaId}")
    fun agenda(
        @PathVariable noteId: String,
        @PathVariable agendaId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<AgentAgendaPageResponse.Agenda>> {
        val result = agendaPage(noteId, null, 1, agendaId = agendaId).agendas.single()
        val response = AgentAgendaPageResponse.Agenda(result.agendaId, result.title, result.completed, result.summary)
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v2/notes/{noteId}/query/proposal-candidates")
    fun proposalCandidates(
        @PathVariable noteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @Valid @ModelAttribute candidates: AgentCandidateRefsRequest,
        @Valid @ModelAttribute filter: AgentProposalFilterRequest,
    ): ResponseEntity<AppResponse<AgentProposalCandidatesResponse>> {
        val result =
            proposalCandidates(noteId, candidates.proposalKeys(), candidates.afterCandidateIndex, filter.toQuery())
        return ResponseEntity.ok(AppResponse.success(AgentProposalCandidatesResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v2/notes/{noteId}/query/proposals/{proposalId}")
    fun proposalSource(
        @PathVariable noteId: String,
        @PathVariable proposalId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @RequestParam(required = false) revision: Long?,
        @RequestParam(required = false) afterCitationId: String?,
        @RequestParam(required = false) evidenceLimit: Int?,
        @RequestParam(required = false) afterAgendaId: String?,
        @RequestParam(required = false) agendaLimit: Int?,
    ): ResponseEntity<AppResponse<AgentProposalSourceResponse>> {
        val result =
            proposalSource(noteId, proposalId, revision, afterCitationId, evidenceLimit, afterAgendaId, agendaLimit)
        return ResponseEntity.ok(AppResponse.success(AgentProposalSourceResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v2/notes/{noteId}/query/proposal-relations")
    fun proposalRelations(
        @PathVariable noteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @Valid @ModelAttribute query: AgentProposalGraphRequest,
    ): ResponseEntity<AppResponse<AgentProposalGraphResponse>> {
        val result = proposalRelations(noteId, query.toQuery())
        return ResponseEntity.ok(AppResponse.success(AgentProposalGraphResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v2/notes/{noteId}/query/agendas")
    fun agendas(
        @PathVariable noteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @RequestParam(required = false) afterAgendaId: String?,
        @RequestParam(required = false) limit: Int?,
        @RequestParam(required = false) proposalId: String?,
    ): ResponseEntity<AppResponse<AgentAgendaPageResponse>> {
        val result = agendaPage(noteId, afterAgendaId, limit, proposalId)
        return ResponseEntity.ok(AppResponse.success(AgentAgendaPageResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v2/notes/{noteId}/query/proposals")
    fun proposals(
        @PathVariable noteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @Valid @ModelAttribute query: AgentProposalFilterRequest,
    ): ResponseEntity<AppResponse<AgentProposalPageResponse>> {
        val result = proposalPage(noteId, query.toQuery())
        return ResponseEntity.ok(AppResponse.success(AgentProposalPageResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v2/notes/{noteId}/query/transcript")
    fun transcript(
        @PathVariable noteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @RequestParam(defaultValue = "0") afterSequence: Long,
        @RequestParam(required = false) throughSequence: Long?,
        @RequestParam(required = false) limit: Int?,
    ): ResponseEntity<AppResponse<AgentTranscriptPageResponse>> {
        val result = transcriptPage(noteId, afterSequence, throughSequence, limit)
        return ResponseEntity.ok(AppResponse.success(AgentTranscriptPageResponse.from(result)))
    }
    private fun readableNotes(projectId: String, turnId: String): Set<String>? {
        val cards = scope.cardsOf(turnId)
        return if (cards == null || projectId in cards.projects) null else cards.notes
    }
}
