package com.heymoa.project.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.project.application.GetProjectKnowledgeService
import com.heymoa.project.application.ListProjectKnowledgeService
import com.heymoa.project.application.ReadProjectConceptSummaryService
import com.heymoa.project.presentation.api.dto.ProjectConceptSummaryResponse
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeDetailResponse
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeListResponse
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Pattern
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

private const val TSID_PATTERN = "^[0-9A-HJKMNP-TV-Z]{13}$"

@RestController
class ProjectKnowledgeController(
    private val listKnowledge: ListProjectKnowledgeService,
    private val getKnowledge: GetProjectKnowledgeService,
    private val readSummary: ReadProjectConceptSummaryService,
) {
    @GetMapping("/internal/v1/projects/{projectId}/knowledge/items")
    fun list(
        @PathVariable @Pattern(regexp = TSID_PATTERN) projectId: String,
        @RequestParam @Pattern(regexp = TSID_PATTERN) workspaceId: String,
        @RequestParam @Pattern(regexp = TSID_PATTERN) requestedBy: String,
        @RequestParam(required = false) @Min(0) approvalVersion: Long?,
        @RequestParam(required = false) @Pattern(regexp = TSID_PATTERN) afterItemId: String?,
        @RequestParam(defaultValue = "50") @Min(1) @Max(100) limit: Int,
        @RequestParam(defaultValue = "true") currentOnly: Boolean,
    ) = AppResponse.success(
        ProjectKnowledgeListResponse.from(
            listKnowledge(requestedBy, workspaceId, projectId, approvalVersion, afterItemId, limit, currentOnly),
        ),
    )

    @GetMapping("/internal/v1/projects/{projectId}/knowledge/items/{itemId}")
    fun detail(
        @PathVariable @Pattern(regexp = TSID_PATTERN) projectId: String,
        @PathVariable @Pattern(regexp = TSID_PATTERN) itemId: String,
        @RequestParam @Pattern(regexp = TSID_PATTERN) workspaceId: String,
        @RequestParam @Pattern(regexp = TSID_PATTERN) requestedBy: String,
        @RequestParam(required = false) @Min(0) approvalVersion: Long?,
        @RequestParam(required = false) @Pattern(regexp = TSID_PATTERN) afterRelationId: String?,
        @RequestParam(required = false) @Pattern(regexp = TSID_PATTERN) afterEvidenceId: String?,
        @RequestParam(defaultValue = "50") @Min(0) @Max(100) relationLimit: Int,
        @RequestParam(defaultValue = "50") @Min(0) @Max(100) evidenceLimit: Int,
    ) = AppResponse.success(
        ProjectKnowledgeDetailResponse.from(
            getKnowledge(
                requestedBy, workspaceId, projectId, itemId, approvalVersion,
                afterRelationId, afterEvidenceId, relationLimit, evidenceLimit,
            ),
        ),
    )

    @GetMapping("/internal/v1/projects/{projectId}/knowledge/concept-summary")
    fun summary(
        @PathVariable @Pattern(regexp = TSID_PATTERN) projectId: String,
        @RequestParam @Pattern(regexp = TSID_PATTERN) workspaceId: String,
        @RequestParam @Pattern(regexp = TSID_PATTERN) requestedBy: String,
        @RequestParam(required = false) @Min(0) approvalVersion: Long?,
    ) = AppResponse.success(
        ProjectConceptSummaryResponse.from(readSummary(requestedBy, workspaceId, projectId, approvalVersion)),
    )
}
