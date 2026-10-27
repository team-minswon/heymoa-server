package com.heymoa.project.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.project.application.ExpandProjectKnowledgeRelationsService
import com.heymoa.project.application.GetMeetingRecordChangesService
import com.heymoa.project.application.GetProjectKnowledgeChangesService
import com.heymoa.project.application.GetProjectKnowledgeService
import com.heymoa.project.application.ListProjectKnowledgeService
import com.heymoa.project.application.ReadProjectConceptSummaryService
import com.heymoa.project.presentation.api.dto.MeetingRecordChangesResponse
import com.heymoa.project.presentation.api.dto.ProjectConceptSummaryResponse
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeChangeCursorCodec
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeChangesResponse
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeDetailRequest
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeDetailResponse
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeListRequest
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeListResponse
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeRelationsRequest
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeRelationsResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Pattern
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class ProjectKnowledgeController(
    private val listKnowledge: ListProjectKnowledgeService,
    private val getKnowledge: GetProjectKnowledgeService,
    private val expandRelations: ExpandProjectKnowledgeRelationsService,
    private val readSummary: ReadProjectConceptSummaryService,
    private val getChanges: GetProjectKnowledgeChangesService,
    private val getRecordChanges: GetMeetingRecordChangesService,
) {
    @GetMapping("/internal/v1/projects/{projectId}/knowledge/items")
    fun list(
        @PathVariable projectId: String,
        @RequestParam workspaceId: String,
        @RequestParam requestedBy: String,
        @Valid @ModelAttribute request: ProjectKnowledgeListRequest,
    ): ResponseEntity<AppResponse<ProjectKnowledgeListResponse>> {
        val result = listKnowledge(requestedBy, workspaceId, projectId, request.toQuery())
        return ResponseEntity.ok(AppResponse.success(ProjectKnowledgeListResponse.from(result)))
    }

    @GetMapping("/internal/v1/projects/{projectId}/knowledge/items/{itemId}")
    fun detail(
        @PathVariable projectId: String,
        @PathVariable itemId: String,
        @RequestParam workspaceId: String,
        @RequestParam requestedBy: String,
        @Valid @ModelAttribute request: ProjectKnowledgeDetailRequest,
    ): ResponseEntity<AppResponse<ProjectKnowledgeDetailResponse>> {
        val result = getKnowledge(requestedBy, workspaceId, projectId, itemId, request.toQuery())
        return ResponseEntity.ok(AppResponse.success(ProjectKnowledgeDetailResponse.from(result)))
    }

    @GetMapping("/internal/v1/projects/{projectId}/knowledge/relations")
    fun relations(
        @PathVariable projectId: String,
        @RequestParam workspaceId: String,
        @RequestParam requestedBy: String,
        @Valid @ModelAttribute request: ProjectKnowledgeRelationsRequest,
    ): ResponseEntity<AppResponse<ProjectKnowledgeRelationsResponse>> {
        val result = expandRelations(requestedBy, workspaceId, projectId, request.toQuery())
        return ResponseEntity.ok(AppResponse.success(ProjectKnowledgeRelationsResponse.from(result)))
    }

    @GetMapping("/internal/v1/projects/{projectId}/knowledge/concept-summary")
    fun summary(
        @PathVariable projectId: String,
        @RequestParam workspaceId: String,
        @RequestParam requestedBy: String,
        @RequestParam(required = false) @Min(0) approvalVersion: Long?,
    ): ResponseEntity<AppResponse<ProjectConceptSummaryResponse>> {
        val result = readSummary(requestedBy, workspaceId, projectId, approvalVersion)
        return ResponseEntity.ok(AppResponse.success(ProjectConceptSummaryResponse.from(result)))
    }

    /** 승인 판 [since] 뒤에 바뀐 항목입니다. 처음 따라잡을 때는 0 을 줍니다. */
    @GetMapping("/internal/v1/projects/{projectId}/knowledge/changes")
    fun changes(
        @PathVariable projectId: String,
        @RequestParam workspaceId: String,
        @RequestParam requestedBy: String,
        @RequestParam @Min(0) since: Long,
        @RequestParam(required = false) @Pattern(regexp = ProjectKnowledgeChangeCursorCodec.PATTERN) cursor: String?,
        @RequestParam(defaultValue = "100") @Min(1) @Max(500) limit: Int,
    ): ResponseEntity<AppResponse<ProjectKnowledgeChangesResponse>> {
        val result = getChanges(
            requestedBy,
            workspaceId,
            projectId,
            since,
            cursor?.let(ProjectKnowledgeChangeCursorCodec::decode),
            limit,
        )
        return ResponseEntity.ok(AppResponse.success(ProjectKnowledgeChangesResponse.from(result)))
    }

    /**
     * 승인 판 [since] 뒤에 승인된 회의록 전용 결정·할 일입니다(APP-1459). 매개변수·커서·충돌은 [changes] 와 같습니다.
     * 처음 따라잡을 때는 0 을 줍니다.
     */
    @GetMapping("/internal/v1/projects/{projectId}/meeting-records/changes")
    fun meetingRecordChanges(
        @PathVariable projectId: String,
        @RequestParam workspaceId: String,
        @RequestParam requestedBy: String,
        @RequestParam @Min(0) since: Long,
        @RequestParam(required = false) @Pattern(regexp = ProjectKnowledgeChangeCursorCodec.PATTERN) cursor: String?,
        @RequestParam(defaultValue = "100") @Min(1) @Max(500) limit: Int,
    ): ResponseEntity<AppResponse<MeetingRecordChangesResponse>> {
        val result = getRecordChanges(
            requestedBy,
            workspaceId,
            projectId,
            since,
            cursor?.let(ProjectKnowledgeChangeCursorCodec::decode),
            limit,
        )
        return ResponseEntity.ok(AppResponse.success(MeetingRecordChangesResponse.from(result)))
    }
}
