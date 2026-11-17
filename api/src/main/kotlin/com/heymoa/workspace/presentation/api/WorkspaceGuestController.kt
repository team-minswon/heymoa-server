package com.heymoa.workspace.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.workspace.application.CreateWorkspaceGuestService
import com.heymoa.workspace.application.DeleteWorkspaceGuestService
import com.heymoa.workspace.application.GetWorkspaceGuestsService
import com.heymoa.workspace.application.LinkWorkspaceGuestService
import com.heymoa.workspace.application.PreviewWorkspaceGuestLinkService
import com.heymoa.workspace.application.RenameWorkspaceGuestService
import com.heymoa.workspace.presentation.api.dto.CreateWorkspaceGuestRequest
import com.heymoa.workspace.presentation.api.dto.DeleteWorkspaceGuestResponse
import com.heymoa.workspace.presentation.api.dto.GuestLinkResponse
import com.heymoa.workspace.presentation.api.dto.LinkWorkspaceGuestRequest
import com.heymoa.workspace.presentation.api.dto.RenameWorkspaceGuestRequest
import com.heymoa.workspace.presentation.api.dto.WorkspaceGuestListResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceGuestResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class WorkspaceGuestController(
    private val getWorkspaceGuestsService: GetWorkspaceGuestsService,
    private val deleteWorkspaceGuestService: DeleteWorkspaceGuestService,
    private val previewWorkspaceGuestLinkService: PreviewWorkspaceGuestLinkService,
    private val linkWorkspaceGuestService: LinkWorkspaceGuestService,
    private val renameWorkspaceGuestService: RenameWorkspaceGuestService,
    private val createWorkspaceGuestService: CreateWorkspaceGuestService,
) {
    @GetMapping("/v1/workspaces/{workspaceId}/guests")
    fun getWorkspaceGuests(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @RequestParam(required = false) @Min(1) @Max(MAX_LIMIT) limit: Int?,
        @RequestParam(required = false) afterDisplayName: String?,
        @RequestParam(required = false) afterGuestId: String?,
    ): ResponseEntity<AppResponse<WorkspaceGuestListResponse>> {
        val page = getWorkspaceGuestsService(workspaceId, principal.userId, limit, afterDisplayName, afterGuestId)
        return ResponseEntity.ok(AppResponse.success(WorkspaceGuestListResponse.from(page)))
    }

    @PostMapping("/v1/workspaces/{workspaceId}/guests")
    fun createWorkspaceGuest(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: CreateWorkspaceGuestRequest,
    ): ResponseEntity<AppResponse<WorkspaceGuestResponse>> {
        val result = createWorkspaceGuestService(workspaceId, principal.userId, request.displayName)
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(WorkspaceGuestResponse.from(result)))
    }

    @PatchMapping("/v1/workspaces/{workspaceId}/guests/{guestId}")
    fun renameWorkspaceGuest(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable guestId: String,
        @Valid @RequestBody request: RenameWorkspaceGuestRequest,
    ): ResponseEntity<AppResponse<WorkspaceGuestResponse>> {
        val result = renameWorkspaceGuestService(workspaceId, principal.userId, guestId, request.displayName)
        return ResponseEntity.ok(AppResponse.success(WorkspaceGuestResponse.from(result)))
    }

    @DeleteMapping("/v1/workspaces/{workspaceId}/guests/{guestId}")
    fun deleteWorkspaceGuest(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable guestId: String,
    ): ResponseEntity<AppResponse<DeleteWorkspaceGuestResponse>> {
        val affectedNoteCount = deleteWorkspaceGuestService(workspaceId, principal.userId, guestId)
        return ResponseEntity.ok(AppResponse.success(DeleteWorkspaceGuestResponse(affectedNoteCount)))
    }

    @PostMapping("/v1/workspaces/{workspaceId}/guests/{guestId}/link-preview")
    fun previewWorkspaceGuestLink(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable guestId: String,
        @Valid @RequestBody request: LinkWorkspaceGuestRequest,
    ): ResponseEntity<AppResponse<GuestLinkResponse>> {
        val result = previewWorkspaceGuestLinkService(
            workspaceId,
            principal.userId,
            guestId,
            request.targetUserId,
        )
        return ResponseEntity.ok(AppResponse.success(GuestLinkResponse.from(result)))
    }

    @PostMapping("/v1/workspaces/{workspaceId}/guests/{guestId}/link")
    fun linkWorkspaceGuest(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable guestId: String,
        @Valid @RequestBody request: LinkWorkspaceGuestRequest,
    ): ResponseEntity<AppResponse<GuestLinkResponse>> {
        val result = linkWorkspaceGuestService(workspaceId, principal.userId, guestId, request.targetUserId)
        return ResponseEntity.ok(AppResponse.success(GuestLinkResponse.from(result)))
    }

    private companion object {
        const val MAX_LIMIT = 100L
    }
}
