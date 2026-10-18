package com.heymoa.project.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.project.application.AddProjectTermService
import com.heymoa.project.application.DeleteProjectTermService
import com.heymoa.project.application.GetProjectTermsService
import com.heymoa.project.application.dto.AddProjectTermCommand
import com.heymoa.project.presentation.api.dto.ProjectTermListResponse
import com.heymoa.project.presentation.api.dto.ProjectTermResponse
import com.heymoa.workspace.presentation.api.dto.TermRequest
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/** 프로젝트 전사 용어 사전. 멤버 전원이 읽고 고친다. 응답은 용어마다 워크스페이스 사전에도 있는지(`inWorkspace`)를 싣는다. */
@RestController
class ProjectTermController(
    private val getProjectTermsService: GetProjectTermsService,
    private val addProjectTermService: AddProjectTermService,
    private val deleteProjectTermService: DeleteProjectTermService,
) {
    @GetMapping("/v1/workspaces/{workspaceId}/projects/{projectId}/terms")
    fun getTerms(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
    ): ResponseEntity<AppResponse<ProjectTermListResponse>> {
        val result = getProjectTermsService(principal.userId, workspaceId, projectId)
        return ResponseEntity.ok(AppResponse.success(ProjectTermListResponse.from(result)))
    }

    /** 같은 용어(대소문자 무시)가 이미 있으면 그 항목을 200 으로 돌려준다. 새로 만들면 201. */
    @PostMapping("/v1/workspaces/{workspaceId}/projects/{projectId}/terms")
    fun addTerm(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @Valid @RequestBody request: TermRequest,
    ): ResponseEntity<AppResponse<ProjectTermResponse>> {
        val command = AddProjectTermCommand(principal.userId, workspaceId, projectId, request.term)
        val result = addProjectTermService(command)
        val status = if (result.created) HttpStatus.CREATED else HttpStatus.OK
        return ResponseEntity.status(status).body(AppResponse.success(ProjectTermResponse.from(result.term)))
    }

    /** 이미 없는 용어를 지워도 204 다. */
    @DeleteMapping("/v1/workspaces/{workspaceId}/projects/{projectId}/terms/{termId}")
    fun deleteTerm(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @PathVariable termId: String,
    ): ResponseEntity<Void> {
        deleteProjectTermService(principal.userId, workspaceId, projectId, termId)
        return ResponseEntity.noContent().build()
    }
}
