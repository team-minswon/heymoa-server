package com.heymoa.feedback.application.dto

import com.heymoa.feedback.domain.FeedbackKind
import java.time.Instant

data class AdminFeedbackProjection(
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
)

data class AdminFeedbackPage(val items: List<AdminFeedbackProjection>, val hasMore: Boolean)
