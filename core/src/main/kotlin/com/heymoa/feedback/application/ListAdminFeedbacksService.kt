package com.heymoa.feedback.application

import com.heymoa.feedback.application.dto.AdminFeedbackPage
import com.heymoa.user.application.OperatorAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/** 운영자가 전체 문의를 본다(APP-1615). 감사 로그에는 운영자 id·거름·건수만 싣는다 — 문의·답변 본문과 이름·이메일은 싣지 않는다. */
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
        // 한 줄 더 읽어 다음 쪽이 있는지 정한다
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
