package com.heymoa.feedback.application

import com.heymoa.feedback.domain.Feedback

interface FeedbackRepository {
    /** 반환값이 id·감사 시각이 채워진 모델이다. 넘긴 인스턴스는 바뀌지 않는다. */
    fun save(feedback: Feedback): Feedback

    /** 최신순. */
    fun findRecentByUserId(userId: String, limit: Int): List<Feedback>
}
