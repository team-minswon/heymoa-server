package com.heymoa.project.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.project.application.ApproveMeetingReviewService
import com.heymoa.project.presentation.api.dto.MeetingApprovalRequest
import com.heymoa.project.presentation.api.dto.MeetingApprovalResponse
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper

@RestController
class ApproveMeetingReviewController(
    private val approveMeetingReview: ApproveMeetingReviewService,
    private val mapper: ObjectMapper,
) {
    @PostMapping("/v1/notes/{noteId}/approval")
    fun approve(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @RequestBody @Valid request: MeetingApprovalRequest,
    ): ResponseEntity<AppResponse<MeetingApprovalResponse>> {
        val command = request.toCommand(principal.userId, noteId, mapper.writeValueAsString(request))
        return ResponseEntity.ok(AppResponse.success(MeetingApprovalResponse.from(approveMeetingReview(command))))
    }
}
