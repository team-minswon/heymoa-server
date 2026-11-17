package com.heymoa.feedback.application

import com.heymoa.feedback.domain.Feedback

interface FeedbackRepository {
    fun save(feedback: Feedback): Feedback

    fun findById(id: String): Feedback?

    fun findByIdForUpdate(id: String): Feedback?

    /** 답변을 넣거나 고치고 `answered_at` 을 DB 의 지금 시각으로 적습니다. 고친 행을 돌려주고, 행이 없으면 null 입니다. */
    fun registerAnswer(id: String, answer: String): Feedback?

    fun findRecentByUserId(userId: String, limit: Int): List<Feedback>

    /** 답변이 있고 안 읽은 문의의 읽음 시각을 DB 의 지금 시각으로 채우고 바꾼 행 수를 돌려줍니다. */
    fun markAnswersSeen(userId: String): Int
}
