package com.heymoa.feedback.application

import com.heymoa.feedback.domain.Feedback

interface FeedbackRepository {
    /** 반환값이 id·감사 시각이 채워진 모델이다. 넘긴 인스턴스는 바뀌지 않는다. */
    fun save(feedback: Feedback): Feedback

    fun findById(id: String): Feedback?

    fun findByIdForUpdate(id: String): Feedback?

    /**
     * 답변을 넣거나 고치고 `answered_at` 을 **DB 의 지금 시각**으로 적는다. 고친 행을 돌려주고, 행이 없으면 null 이다.
     * 고치면 `answered_at` 이 늦어져 사용자에게 다시 「새 답변」이 된다(읽음 판정 `answer_seen_at >= answered_at`).
     */
    fun registerAnswer(id: String, answer: String): Feedback?

    /** 최신순. */
    fun findRecentByUserId(userId: String, limit: Int): List<Feedback>

    /**
     * [userId] 의 문의 중 답변이 있고 아직 안 읽은 것의 읽음 시각을 DB 의 지금 시각으로 채운다. 바꾼 행 수를 돌려준다.
     * 이미 읽은 것은 건드리지 않으니 몇 번 불러도 같다.
     */
    fun markAnswersSeen(userId: String): Int
}
