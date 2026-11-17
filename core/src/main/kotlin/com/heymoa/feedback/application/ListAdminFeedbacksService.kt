package com.heymoa.feedback.application

import com.heymoa.feedback.application.dto.AdminFeedbackPage
import com.heymoa.user.application.OperatorAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class ListAdminFeedbacksService(private val operators: OperatorAccessHandler, private val feedbacks: AdminFeedbackDao) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(readOnly = true)
    operator fun invoke(
        operatorUserId: String,
        answered: Boolean?,
        afterCreatedAt: Instant?,
        afterFeedbackId: String?,
        limit: Int,
    ): AdminFeedbackPage {
        operators.require(operatorUserId)
        val page = feedbacks.findPage(answered, afterCreatedAt, afterFeedbackId, limit + 1)
        val hasMore = page.size > limit
        val items = page.take(limit)
        log.info(
            "운영자 조회 완료: userId={}, target=feedbacks, answered={}, count={}",
            operatorUserId,
            answered,
            items.size,
        )
        return AdminFeedbackPage(items, hasMore)
    }
}
