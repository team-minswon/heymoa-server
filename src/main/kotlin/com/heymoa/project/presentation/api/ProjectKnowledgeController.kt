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
import io.hypersistence.tsid.TSID
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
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
        @PathVariable projectId: TSID,
        @RequestParam workspaceId: TSID,
        @RequestParam requestedBy: TSID,
        @Valid @ModelAttribute request: ProjectKnowledgeListRequest,
    ) = AppResponse.success(
        ProjectKnowledgeListResponse.from(
            listKnowledge(
                requestedBy.toString(),
                workspaceId.toString(),
                projectId.toString(),
                request.toQuery(),
            ),
        ),
    )

    @GetMapping("/internal/v1/projects/{projectId}/knowledge/items/{itemId}")
    fun detail(
        @PathVariable projectId: TSID,
        @PathVariable itemId: TSID,
        @RequestParam workspaceId: TSID,
        @RequestParam requestedBy: TSID,
        @Valid @ModelAttribute request: ProjectKnowledgeDetailRequest,
    ) = AppResponse.success(
        ProjectKnowledgeDetailResponse.from(
            getKnowledge(
                requestedBy.toString(),
                workspaceId.toString(),
                projectId.toString(),
                itemId.toString(),
                request.toQuery(),
            ),
        ),
    )

    @GetMapping("/internal/v1/projects/{projectId}/knowledge/relations")
    fun relations(
        @PathVariable projectId: TSID,
        @RequestParam workspaceId: TSID,
        @RequestParam requestedBy: TSID,
        @Valid @ModelAttribute request: ProjectKnowledgeRelationsRequest,
    ) = AppResponse.success(
        ProjectKnowledgeRelationsResponse.from(
            expandRelations(
                requestedBy.toString(),
                workspaceId.toString(),
                projectId.toString(),
                request.toQuery(),
            ),
        ),
    )

    @GetMapping("/internal/v1/projects/{projectId}/knowledge/concept-summary")
    fun summary(
        @PathVariable projectId: TSID,
        @RequestParam workspaceId: TSID,
        @RequestParam requestedBy: TSID,
        @RequestParam(required = false) @Min(0) approvalVersion: Long?,
    ) = AppResponse.success(
        ProjectConceptSummaryResponse.from(
            readSummary(requestedBy.toString(), workspaceId.toString(), projectId.toString(), approvalVersion),
        ),
    )
}
