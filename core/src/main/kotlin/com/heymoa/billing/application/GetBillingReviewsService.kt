package com.heymoa.billing.application

import com.heymoa.user.application.OperatorAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 운영자가 봐야 하는 결제 항목(APP-1576). 감시의 수동 확인 대기와 같은 조건이다. 운영자가 아니면 404 다. */
@Service
class GetBillingReviewsService(
    private val reviews: BillingWatchRepository,
    private val operators: OperatorAccessHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(readOnly = true)
    operator fun invoke(operatorUserId: String): List<BillingReview> {
        operators.require(operatorUserId)
        val found = reviews.findReviews()
        log.info("운영자 조회 완료: userId={}, target=billing_reviews, count={}", operatorUserId, found.size)
        return found
    }
}
