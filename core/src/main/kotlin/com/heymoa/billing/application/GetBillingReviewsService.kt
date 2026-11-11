package com.heymoa.billing.application

import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
import com.heymoa.shared.infra.BillingProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 운영자가 봐야 하는 결제 항목(APP-1576). 감시의 수동 확인 대기와 같은 조건이다. 운영자가 아니면 404 다. */
@Service
class GetBillingReviewsService(private val reviews: BillingWatchRepository, private val properties: BillingProperties) {
    @Transactional(readOnly = true)
    operator fun invoke(operatorUserId: String): List<BillingReview> {
        if (!properties.isOperator(operatorUserId)) throw BillingPaymentNotFoundException()
        return reviews.findReviews()
    }
}
