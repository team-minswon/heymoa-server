package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingPaymentDetail
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetMyBillingPaymentsService(
    private val attempts: PaymentAttemptRepository,
    private val view: BillingPaymentViewHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String): List<BillingPaymentDetail> =
        attempts.findAllByPayerUserId(userId, MAX_ITEMS).map { view.detailOf(it, userId) }

    companion object {
        const val MAX_ITEMS = 100
    }
}
