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

/** 워크스페이스 전사 용어 사전. 멤버 전원이 읽고 고친다. 항목 단위라 동시에 고쳐도 서로의 추가가 사라지지 않는다. */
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

    /** 같은 용어(대소문자 무시)가 이미 있으면 새로 만들지 않고 그 항목을 200 으로 돌려준다. 새로 만들면 201. */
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

    /**
     * 용어 여러 개를 한 번에 더한다(최대 100개). 한도를 넘어도 409 로 막지 않고 들어갈 만큼 넣은 뒤 나머지는 `rejected` 에 사유와 함께 돌려준다.
     * 이미 있던 용어는 `existing` 이다. 항상 200.
     */
    @PostMapping("/v1/workspaces/{workspaceId}/terms/batch")
    fun addTerms(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: TermBatchRequest,
    ): ResponseEntity<AppResponse<WorkspaceTermBatchResponse>> {
        val result = addWorkspaceTermsService(AddWorkspaceTermsCommand(principal.userId, workspaceId, request.terms))
        return ResponseEntity.ok(AppResponse.success(WorkspaceTermBatchResponse.from(result)))
    }

    /** 이미 없는 용어를 지워도 204 다. */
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
