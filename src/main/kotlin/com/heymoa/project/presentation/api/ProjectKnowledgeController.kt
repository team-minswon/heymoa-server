package com.heymoa.project.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.project.application.ExpandProjectKnowledgeRelationsService
import com.heymoa.project.application.GetProjectKnowledgeService
import com.heymoa.project.application.ListProjectKnowledgeService
import com.heymoa.project.application.ReadProjectConceptSummaryService
import com.heymoa.project.presentation.api.dto.ProjectConceptSummaryResponse
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeDetailRequest
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeDetailResponse
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeListRequest
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeListResponse
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeRelationsRequest
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeRelationsResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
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
}
