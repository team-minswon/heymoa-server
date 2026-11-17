package com.heymoa.billing.application

import com.heymoa.user.application.OperatorAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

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
