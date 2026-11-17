package com.heymoa.workspace.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.workspace.application.AddWorkspaceTermService
import com.heymoa.workspace.application.AddWorkspaceTermsService
import com.heymoa.workspace.application.DeleteWorkspaceTermService
import com.heymoa.workspace.application.GetWorkspaceTermsService
import com.heymoa.workspace.application.dto.AddWorkspaceTermCommand
import com.heymoa.workspace.application.dto.AddWorkspaceTermsCommand
import com.heymoa.workspace.presentation.api.dto.TermBatchRequest
import com.heymoa.workspace.presentation.api.dto.TermRequest
import com.heymoa.workspace.presentation.api.dto.WorkspaceTermBatchResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceTermListResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceTermResponse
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

@RestController
class WorkspaceTermController(
    private val getWorkspaceTermsService: GetWorkspaceTermsService,
    private val addWorkspaceTermService: AddWorkspaceTermService,
    private val addWorkspaceTermsService: AddWorkspaceTermsService,
    private val deleteWorkspaceTermService: DeleteWorkspaceTermService,
) {
    @GetMapping("/v1/workspaces/{workspaceId}/terms")
    fun getTerms(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
    ): ResponseEntity<AppResponse<WorkspaceTermListResponse>> {
        val result = getWorkspaceTermsService(principal.userId, workspaceId)
        return ResponseEntity.ok(AppResponse.success(WorkspaceTermListResponse.from(result)))
    }

    /** 같은 용어(대소문자 무시)가 이미 있으면 그 항목을 200 으로, 새로 만들면 201 로 돌려줍니다. */
    @PostMapping("/v1/workspaces/{workspaceId}/terms")
    fun addTerm(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: TermRequest,
    ): ResponseEntity<AppResponse<WorkspaceTermResponse>> {
        val result = addWorkspaceTermService(AddWorkspaceTermCommand(principal.userId, workspaceId, request.term))
        val status = if (result.created) HttpStatus.CREATED else HttpStatus.OK
        return ResponseEntity.status(status).body(AppResponse.success(WorkspaceTermResponse.from(result.term)))
    }

    /** 한도를 넘어도 409 로 막지 않고 못 넣은 것은 `rejected`, 이미 있던 것은 `existing` 에 담아 늘 200 입니다. */
    @PostMapping("/v1/workspaces/{workspaceId}/terms/batch")
    fun addTerms(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: TermBatchRequest,
    ): ResponseEntity<AppResponse<WorkspaceTermBatchResponse>> {
        val result = addWorkspaceTermsService(AddWorkspaceTermsCommand(principal.userId, workspaceId, request.terms))
        return ResponseEntity.ok(AppResponse.success(WorkspaceTermBatchResponse.from(result)))
    }

    @DeleteMapping("/v1/workspaces/{workspaceId}/terms/{termId}")
    fun deleteTerm(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable termId: String,
    ): ResponseEntity<Void> {
        deleteWorkspaceTermService(principal.userId, workspaceId, termId)
        return ResponseEntity.noContent().build()
    }
}
