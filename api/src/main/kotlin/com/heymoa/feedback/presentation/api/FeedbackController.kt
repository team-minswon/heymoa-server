package com.heymoa.feedback.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.feedback.application.CreateFeedbackService
import com.heymoa.feedback.application.ListMyFeedbacksService
import com.heymoa.feedback.application.MarkFeedbackAnswersSeenService
import com.heymoa.feedback.presentation.api.dto.CreateFeedbackRequest
import com.heymoa.feedback.presentation.api.dto.FeedbackListResponse
import com.heymoa.feedback.presentation.api.dto.FeedbackResponse
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class FeedbackController(
    private val createFeedbackService: CreateFeedbackService,
    private val listMyFeedbacksService: ListMyFeedbacksService,
    private val markFeedbackAnswersSeenService: MarkFeedbackAnswersSeenService,
) {
    @PostMapping("/v1/feedbacks")
    fun createFeedback(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: CreateFeedbackRequest,
    ): ResponseEntity<AppResponse<FeedbackResponse>> {
        val saved = createFeedbackService(principal.userId, request.kind, request.message)
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(FeedbackResponse.from(saved)))
    }

    @GetMapping("/v1/feedbacks")
    fun getMyFeedbacks(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<FeedbackListResponse>> =
        ResponseEntity.ok(AppResponse.success(FeedbackListResponse.from(listMyFeedbacksService(principal.userId))))

    /**
     * 「내 문의」를 열었을 때. 본문이 없고 204 다. 대상이 문의 하나가 아니라 내 답변 전체라 경로에 id 를 두지 않고,
     * 상태 전이를 마지막 세그먼트에 적는 관례(`.../cancel`·`.../resolve`)를 따라 `answers/seen` 이다.
     */
    @PostMapping("/v1/feedbacks/answers/seen")
    fun markAnswersSeen(@AuthenticationPrincipal principal: UserPrincipal): ResponseEntity<Unit> {
        markFeedbackAnswersSeenService(principal.userId)
        return ResponseEntity.noContent().build()
    }
}
