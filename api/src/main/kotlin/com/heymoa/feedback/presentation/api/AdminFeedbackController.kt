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

/**
 * 운영자 전용 문의 목록·답변 등록(APP-1398·APP-1615). 운영자만 부르고, 아니면 없는 경로와 같은 404 다 — 본문 검증보다 먼저
 * `OperatorAccessInterceptor` 가 가른다. 답변은 `scripts/answer-feedback.sh` 로 부른다. 답변이 하나뿐이라 `PUT` 이고 다시 부르면 고친다.
 */
@RestController
class AdminFeedbackController(
    private val registerFeedbackAnswerService: RegisterFeedbackAnswerService,
    private val listAdminFeedbacksService: ListAdminFeedbacksService,
) {
    /** 전체 문의를 접수 최신순으로. [answered] 로 답한 것·안 한 것만 거른다. 커서는 둘을 함께 보낸다 — 하나만 오면 처음부터다. */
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
