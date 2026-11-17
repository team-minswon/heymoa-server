package com.heymoa.feedback.application

import com.heymoa.feedback.application.dto.AdminFeedbackProjection
import java.time.Instant

interface AdminFeedbackDao {
    /** [answered] 가 null 이면 거르지 않습니다. 커서는 둘을 함께 받고, 하나라도 없으면 처음부터입니다. */
    fun findPage(
        answered: Boolean?,
        afterCreatedAt: Instant?,
        afterFeedbackId: String?,
        limit: Int,
    ): List<AdminFeedbackProjection>
}
