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
    /** 멤버 누구나 봅니다 — 참석자 후보를 세우는 데 필요하고, 이름은 어차피 회의록에 보입니다. */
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

    /** 멤버 누구나 만듭니다 — 회의의 「참여자 추가」와 같은 권한이고, 어느 회의에도 붙이지 않습니다. */
    @PostMapping("/v1/workspaces/{workspaceId}/guests")
    fun createWorkspaceGuest(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: CreateWorkspaceGuestRequest,
    ): ResponseEntity<AppResponse<WorkspaceGuestResponse>> {
        val result = createWorkspaceGuestService(workspaceId, principal.userId, request.displayName)
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(WorkspaceGuestResponse.from(result)))
    }

    /** ADMIN만 고칩니다. 같은 행의 이름만 바꾸므로 참석자 연결과 화자 지정은 그대로입니다. */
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

    /**
     * ADMIN만 지웁니다. `204`가 아니라 본문을 돌려주는 이유는 **되돌릴 수 없어서**입니다 —
     * 실제로 몇 개의 회의록에서 사라졌는지를 사람이 확인할 수 있어야 합니다.
     */
    @DeleteMapping("/v1/workspaces/{workspaceId}/guests/{guestId}")
    fun deleteWorkspaceGuest(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable guestId: String,
    ): ResponseEntity<AppResponse<DeleteWorkspaceGuestResponse>> {
        val affectedNoteCount = deleteWorkspaceGuestService(workspaceId, principal.userId, guestId)
        return ResponseEntity.ok(AppResponse.success(DeleteWorkspaceGuestResponse(affectedNoteCount)))
    }

    /**
     * 연동하면 어느 회의가 바뀌는가. **아무것도 안 바꾼다.**
     *
     * `GET` 이 아니라 `POST` 인 것은 대상 계정을 본문으로 받기 때문이다. 여러 번 불러도
     * 아무것도 안 바뀐다.
     */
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

    /**
     * 임시 참여자를 계정과 잇는다. **되돌릴 수 없다.**
     *
     * 응답이 미리보기와 같은 모양이지만 **미리보기 숫자를 그대로 쓰지 않고 다시 판정한 값**이다.
     * 그 사이에 다른 사람이 화자를 고쳤으면 달라지고, 화면은 이 값을 보여줘야 한다.
     */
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
