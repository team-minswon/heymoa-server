package com.heymoa.feedback.application

import com.heymoa.feedback.application.dto.AdminFeedbackProjection
import java.time.Instant

/** 운영자 문의 목록 조회(APP-1615). 모든 사용자의 문의를 `(createdAt, feedbackId)` 내림차순으로 읽는다. */
interface AdminFeedbackDao {
    /** [answered] 가 null 이면 거르지 않는다. 커서는 둘을 함께 받고, 하나라도 없으면 처음부터다. */
    fun findPage(
        answered: Boolean?,
        afterCreatedAt: Instant?,
        afterFeedbackId: String?,
        limit: Int,
    ): List<AdminFeedbackProjection>
}
