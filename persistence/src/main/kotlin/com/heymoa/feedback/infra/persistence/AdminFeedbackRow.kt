package com.heymoa.feedback.infra.persistence

import com.heymoa.feedback.application.dto.AdminFeedbackProjection
import com.heymoa.feedback.domain.FeedbackKind
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** Querydsl 이 읽는 행이다. 포트에는 [AdminFeedbackProjection] 으로 나간다. */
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
