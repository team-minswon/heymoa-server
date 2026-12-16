package com.heymoa.project.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.project.application.CreateProjectDecisionService
import com.heymoa.project.application.EndProjectDecisionService
import com.heymoa.project.application.GetProjectDecisionRevisionsService
import com.heymoa.project.application.GetProjectDecisionService
import com.heymoa.project.application.ListProjectDecisionsService
import com.heymoa.project.application.SupersedeProjectDecisionService
import com.heymoa.project.application.UpdateProjectDecisionService
import com.heymoa.project.application.dto.CreateProjectDecisionCommand
import com.heymoa.project.application.dto.EndProjectDecisionCommand
import com.heymoa.project.application.dto.ProjectDecisionRef
import com.heymoa.project.application.dto.SupersedeProjectDecisionCommand
import com.heymoa.project.application.dto.UpdateProjectDecisionCommand
import com.heymoa.project.presentation.api.dto.CreateProjectDecisionRequest
import com.heymoa.project.presentation.api.dto.EndProjectDecisionRequest
import com.heymoa.project.presentation.api.dto.ProjectDecisionDetailResponse
import com.heymoa.project.presentation.api.dto.ProjectDecisionListResponse
import com.heymoa.project.presentation.api.dto.ProjectDecisionResponse
import com.heymoa.project.presentation.api.dto.ProjectDecisionRevisionListResponse
import com.heymoa.project.presentation.api.dto.SupersedeProjectDecisionRequest
import com.heymoa.project.presentation.api.dto.UpdateProjectDecisionRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/workspaces/{workspaceId}/projects/{projectId}/decisions")
class ProjectDecisionController(
    private val listDecisions: ListProjectDecisionsService,
    private val getDecision: GetProjectDecisionService,
    private val getRevisions: GetProjectDecisionRevisionsService,
    private val createDecision: CreateProjectDecisionService,
    private val updateDecision: UpdateProjectDecisionService,
    private val endDecision: EndProjectDecisionService,
    private val supersedeDecision: SupersedeProjectDecisionService,
) {
    @GetMapping
    fun getProjectDecisions(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @RequestParam(defaultValue = "true") currentOnly: Boolean,
        @RequestParam(required = false) afterId: String?,
        @RequestParam(defaultValue = "50") @Min(1) @Max(MAX_LIMIT) limit: Int,
    ): ResponseEntity<AppResponse<ProjectDecisionListResponse>> {
        val page = listDecisions(principal.userId, workspaceId, projectId, currentOnly, afterId, limit)
        return ResponseEntity.ok(AppResponse.success(ProjectDecisionListResponse.from(page)))
    }

    @GetMapping("/{decisionId}")
    fun getProjectDecision(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @PathVariable decisionId: String,
    ): ResponseEntity<AppResponse<ProjectDecisionDetailResponse>> {
        val detail = getDecision(principal.userId, workspaceId, projectId, decisionId)
        return ResponseEntity.ok(AppResponse.success(ProjectDecisionDetailResponse.from(detail)))
    }

    @GetMapping("/{decisionId}/revisions")
    fun getProjectDecisionRevisions(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @PathVariable decisionId: String,
    ): ResponseEntity<AppResponse<ProjectDecisionRevisionListResponse>> {
        val revisions = getRevisions(principal.userId, workspaceId, projectId, decisionId)
        return ResponseEntity.ok(AppResponse.success(ProjectDecisionRevisionListResponse.from(revisions)))
    }

    @PostMapping
    fun createProjectDecision(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @Valid @RequestBody request: CreateProjectDecisionRequest,
    ): ResponseEntity<AppResponse<ProjectDecisionResponse>> {
        val command = CreateProjectDecisionCommand(principal.userId, workspaceId, projectId, request.content)
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(AppResponse.success(ProjectDecisionResponse.from(createDecision(command))))
    }

    @PutMapping("/{decisionId}")
    fun updateProjectDecision(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @PathVariable decisionId: String,
        @Valid @RequestBody request: UpdateProjectDecisionRequest,
    ): ResponseEntity<AppResponse<ProjectDecisionResponse>> {
        val ref = ref(principal, workspaceId, projectId, decisionId, request.revision)
        val result = updateDecision(UpdateProjectDecisionCommand(ref, request.content))
        return ResponseEntity.ok(AppResponse.success(ProjectDecisionResponse.from(result)))
    }

    @PostMapping("/{decisionId}/end")
    fun endProjectDecision(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @PathVariable decisionId: String,
        @Valid @RequestBody request: EndProjectDecisionRequest,
    ): ResponseEntity<AppResponse<ProjectDecisionResponse>> {
        val ref = ref(principal, workspaceId, projectId, decisionId, request.revision)
        val result = endDecision(EndProjectDecisionCommand(ref, request.reason))
        return ResponseEntity.ok(AppResponse.success(ProjectDecisionResponse.from(result)))
    }

    @PostMapping("/{decisionId}/supersede")
    fun supersedeProjectDecision(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @PathVariable decisionId: String,
        @Valid @RequestBody request: SupersedeProjectDecisionRequest,
    ): ResponseEntity<AppResponse<ProjectDecisionResponse>> {
        val ref = ref(principal, workspaceId, projectId, decisionId, request.revision)
        val result = supersedeDecision(SupersedeProjectDecisionCommand(ref, request.content))
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(AppResponse.success(ProjectDecisionResponse.from(result)))
    }

    private fun ref(
        principal: UserPrincipal,
        workspaceId: String,
        projectId: String,
        decisionId: String,
        revision: Long?,
    ) = ProjectDecisionRef(principal.userId, workspaceId, projectId, decisionId, requireNotNull(revision))

    private companion object {
        const val MAX_LIMIT = 100L
    }
}
