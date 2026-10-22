package com.heymoa.feedback.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.feedback.application.RegisterFeedbackAnswerService
import com.heymoa.feedback.presentation.api.dto.FeedbackAnswerResponse
import com.heymoa.feedback.presentation.api.dto.RegisterFeedbackAnswerRequest
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * 운영자 전용 문의 답변 등록(APP-1398). 로그인 세션 사용자의 이메일이 `feedback.admin.emails` 에 있어야 하고, 아니면 문의가 없을 때와
 * 같은 404 다. 운영자는 `scripts/answer-feedback.sh` 로 부른다. 답변이 하나뿐이라 `PUT` 이고 다시 부르면 고친다.
 */
@RestController
class AdminFeedbackController(private val registerFeedbackAnswerService: RegisterFeedbackAnswerService) {
    @PutMapping("/v1/admin/feedbacks/{feedbackId}/answer")
    fun registerAnswer(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable feedbackId: String,
        @Valid @RequestBody request: RegisterFeedbackAnswerRequest,
    ): ResponseEntity<AppResponse<FeedbackAnswerResponse>> {
        val result = registerFeedbackAnswerService(principal.userId, feedbackId, request.answer, request.renotify)
        return ResponseEntity.ok(AppResponse.success(FeedbackAnswerResponse.from(result)))
    }
}
