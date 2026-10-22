package com.heymoa.feedback.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.feedback.application.RegisterFeedbackAnswerService
import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackKind
import java.time.Instant

data class CreateFeedbackRequest(
    val kind: FeedbackKind,
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = Feedback.MAX_MESSAGE_LENGTH)
    val message: String,
)

data class FeedbackResponse(
    val feedbackId: String,
    val kind: FeedbackKind,
    val message: String,
    val answer: String?,
    val answeredAt: Instant?,
    val answerSeen: Boolean,
    val createdAt: Instant,
) {
    companion object {
        fun from(feedback: Feedback) = FeedbackResponse(
            feedbackId = requireNotNull(feedback.id),
            kind = feedback.kind,
            message = feedback.message,
            answer = feedback.answer,
            answeredAt = feedback.answeredAt,
            answerSeen = feedback.answerSeen,
            createdAt = requireNotNull(feedback.createdAt),
        )
    }
}

data class FeedbackListResponse(val feedbacks: List<FeedbackResponse>) {
    companion object {
        fun from(items: List<Feedback>) = FeedbackListResponse(items.map(FeedbackResponse::from))
    }
}

/** 운영자의 답변 등록(APP-1398). [renotify] 는 이미 답한 문의를 고칠 때 다시 알릴지다 — 처음 등록은 늘 알린다. */
data class RegisterFeedbackAnswerRequest(
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = Feedback.MAX_ANSWER_LENGTH)
    val answer: String,
    val renotify: Boolean = false,
)

/** [notified] 는 이번 등록이 알림(인앱·메일 접수)을 냈는지다. 실제로 받는지는 사용자 설정이 정한다. */
data class FeedbackAnswerResponse(val feedbackId: String, val answeredAt: Instant, val notified: Boolean) {
    companion object {
        fun from(result: RegisterFeedbackAnswerService.Result) = FeedbackAnswerResponse(
            feedbackId = requireNotNull(result.feedback.id),
            answeredAt = requireNotNull(result.feedback.answeredAt),
            notified = result.notified,
        )
    }
}
