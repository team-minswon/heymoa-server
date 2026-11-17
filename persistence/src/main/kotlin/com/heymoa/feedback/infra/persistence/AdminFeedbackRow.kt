package com.heymoa.feedback.infra.persistence

import com.heymoa.feedback.application.dto.AdminFeedbackProjection
import com.heymoa.feedback.domain.FeedbackKind
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class AdminFeedbackRow @QueryProjection constructor(
    val feedbackId: String,
    val kind: FeedbackKind,
    val message: String,
    val createdAt: Instant,
    val answer: String?,
    val answeredAt: Instant?,
    val answerSeenAt: Instant?,
    val userId: String,
    val userName: String?,
    val userEmail: String?,
) {
    fun toProjection() = AdminFeedbackProjection(
        feedbackId = feedbackId,
        kind = kind,
        message = message,
        createdAt = createdAt,
        answer = answer,
        answeredAt = answeredAt,
        answerSeenAt = answerSeenAt,
        userId = userId,
        userName = userName,
        userEmail = userEmail,
    )
}
