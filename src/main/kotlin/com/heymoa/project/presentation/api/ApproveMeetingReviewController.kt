package com.heymoa.project.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.project.application.ApproveMeetingReviewService
import com.heymoa.project.presentation.api.dto.MeetingApprovalResponse
import io.hypersistence.tsid.TSID
import org.springframework.http.MediaType
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class ApproveMeetingReviewController(
    private val reader: MeetingApprovalRequestReader,
    private val approve: ApproveMeetingReviewService,
) {
    @PostMapping("/v1/notes/{noteId}/approval", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun approve(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
        @RequestBody body: String,
    ) = AppResponse.success(
        MeetingApprovalResponse.from(approve(reader.read(principal.userId, noteId.toString(), body))),
    )
}
