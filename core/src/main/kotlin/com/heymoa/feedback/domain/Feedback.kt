package com.heymoa.feedback.domain

import java.time.Instant

/**
 * 사용자가 보낸 문의·피드백이다. 답변은 운영자가 DB 에 직접 채우므로 이 모델에는 답변을 쓰는 동작이 없다.
 * [id] 와 감사 시각은 저장 전에는 null 이다 — 저장소의 `save` 가 돌려준 인스턴스에 채워진다.
 */
class Feedback private constructor(
    val id: String?,
    val userId: String,
    val kind: FeedbackKind,
    val message: String,
    val answer: String?,
    val answeredAt: Instant?,
    val createdAt: Instant?,
) {
    companion object {
        const val MAX_MESSAGE_LENGTH = 1500
        const val MAX_PER_WINDOW = 5
        val RATE_WINDOW: java.time.Duration = java.time.Duration.ofHours(1)

        fun receive(userId: String, kind: FeedbackKind, message: String): Feedback =
            Feedback(null, userId, kind, message, null, null, null)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            userId: String,
            kind: FeedbackKind,
            message: String,
            answer: String?,
            answeredAt: Instant?,
            createdAt: Instant,
        ): Feedback = Feedback(id, userId, kind, message, answer, answeredAt, createdAt)
    }
}
