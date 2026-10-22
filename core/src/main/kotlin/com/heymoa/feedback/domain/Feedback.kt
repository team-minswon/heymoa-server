package com.heymoa.feedback.domain

import java.time.Instant

/**
 * 사용자가 보낸 문의·피드백이다. 답변은 운영자가 답변 등록 API(APP-1398)로 채운다 — 저장소의 `registerAnswer` 가 DB 시계로
 * [answeredAt] 을 적는다(읽음 판정이 DB 시계끼리 비교한다).
 * 읽음 시각은 저장소의 `markAnswersSeen` 이 한 번에 채운다.
 * [id] 와 감사 시각은 저장 전에는 null 이다 — 저장소의 `save` 가 돌려준 인스턴스에 채워진다.
 */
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
    /** 지금 답변을 읽었나. 답을 고쳐 [answeredAt] 이 늦어지면 다시 false 다. 답이 없으면 false 다. */
    val answerSeen: Boolean
        get() = answeredAt != null && answerSeenAt != null && answerSeenAt >= answeredAt

    companion object {
        const val MAX_MESSAGE_LENGTH = 1500

        /** DB `answer VARCHAR(3000)` 과 같다. */
        const val MAX_ANSWER_LENGTH = 3000
        const val MAX_PER_WINDOW = 5
        val RATE_WINDOW: java.time.Duration = java.time.Duration.ofHours(1)

        fun receive(userId: String, kind: FeedbackKind, message: String): Feedback =
            Feedback(null, userId, kind, message, null, null, null, null)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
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
