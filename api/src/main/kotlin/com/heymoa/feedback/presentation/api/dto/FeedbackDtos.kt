package com.heymoa.feedback.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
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
