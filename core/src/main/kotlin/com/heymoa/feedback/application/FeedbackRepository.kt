package com.heymoa.feedback.application

import com.heymoa.feedback.domain.Feedback
import java.time.Instant

interface FeedbackRepository {
    /** 반환값이 id·감사 시각이 채워진 모델이다. 넘긴 인스턴스는 바뀌지 않는다. */
    fun save(feedback: Feedback): Feedback

    /** 최신순. */
    fun findRecentByUserId(userId: String, limit: Int): List<Feedback>

    /**
     * [userId] 의 문의 중 답변이 있고 아직 안 읽은 것의 읽음 시각을 [now] 로 채운다. 바꾼 행 수를 돌려준다.
     * 이미 읽은 것은 건드리지 않으니 몇 번 불러도 같다.
     */
    fun markAnswersSeen(userId: String, now: Instant): Int
}
