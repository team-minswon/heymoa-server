package com.heymoa.project.presentation.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.project.application.ApproveMeetingReviewService
import com.heymoa.project.presentation.api.dto.MeetingApprovalRequest
import com.heymoa.project.presentation.api.dto.MeetingApprovalResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
@Validated
class ApproveMeetingReviewController(
    private val approveMeetingReview: ApproveMeetingReviewService,
    private val mapper: ObjectMapper,
) {
    /**
     * 회의 시작자가 검토본을 확정한다. 같은 `requestId` 와 같은 본문의 재전송은 저장한 결과로 수렴한다.
     *
     * **재전송 대조는 정규화한 본문으로 한다.** 클라이언트가 보낸 원문은 공백·키 순서가 달라질 수 있어
     * 검증을 통과한 DTO 를 다시 직렬화한 것을 저장하고 비교한다.
     */
    @PostMapping("/v1/notes/{noteId}/approval")
    fun approve(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @RequestBody @Valid request: MeetingApprovalRequest,
    ): ResponseEntity<AppResponse<MeetingApprovalResponse>> {
        val command = request.toCommand(principal.userId, noteId, mapper.writeValueAsString(request))
        return ResponseEntity.ok(AppResponse.success(MeetingApprovalResponse.from(approveMeetingReview(command))))
    }
}
