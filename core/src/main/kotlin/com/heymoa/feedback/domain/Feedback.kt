package com.heymoa.feedback.domain

import java.time.Instant

class Feedback private constructor(
    val id: String?,
    val userId: String,
    val kind: FeedbackKind,
    val message: String,
    val answer: String?,
    val answeredAt: Instant?,
    val answerSeenAt: Instant?,
    val createdAt: Instant?,
) {
    val answerSeen: Boolean
        get() = answeredAt != null && answerSeenAt != null && answerSeenAt >= answeredAt

    companion object {
        const val MAX_MESSAGE_LENGTH = 1500

        const val MAX_ANSWER_LENGTH = 3000
        const val MAX_PER_WINDOW = 5
        val RATE_WINDOW: java.time.Duration = java.time.Duration.ofHours(1)

        fun receive(userId: String, kind: FeedbackKind, message: String): Feedback =
            Feedback(null, userId, kind, message, null, null, null, null)

        fun restore(
            id: String,
            userId: String,
            kind: FeedbackKind,
            message: String,
            answer: String?,
            answeredAt: Instant?,
            answerSeenAt: Instant?,
            createdAt: Instant,
        ): Feedback = Feedback(id, userId, kind, message, answer, answeredAt, answerSeenAt, createdAt)
    }
}
