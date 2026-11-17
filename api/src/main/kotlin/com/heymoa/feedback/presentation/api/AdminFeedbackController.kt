package com.heymoa.feedback.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.feedback.application.ListAdminFeedbacksService
import com.heymoa.feedback.application.RegisterFeedbackAnswerService
import com.heymoa.feedback.presentation.api.dto.AdminFeedbackListResponse
import com.heymoa.feedback.presentation.api.dto.FeedbackAnswerResponse
import com.heymoa.feedback.presentation.api.dto.RegisterFeedbackAnswerRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

@RestController
class AdminFeedbackController(
    private val registerFeedbackAnswerService: RegisterFeedbackAnswerService,
    private val listAdminFeedbacksService: ListAdminFeedbacksService,
) {
    @GetMapping("/v1/admin/feedbacks")
    fun listFeedbacks(
        @AuthenticationPrincipal principal: UserPrincipal,
        @RequestParam(required = false) answered: Boolean?,
        @RequestParam(required = false) afterCreatedAt: Instant?,
        @RequestParam(required = false) afterFeedbackId: String?,
        @RequestParam(defaultValue = "100") @Min(1) @Max(500) limit: Int,
    ): ResponseEntity<AppResponse<AdminFeedbackListResponse>> {
        val page = listAdminFeedbacksService(principal.userId, answered, afterCreatedAt, afterFeedbackId, limit)
        return ResponseEntity.ok(AppResponse.success(AdminFeedbackListResponse.from(page)))
    }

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
