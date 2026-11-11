package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingPaymentDetail
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 내 결제 내역. 내가 결제자인 수단으로 청구된 시도만 최신순으로 준다 — 공간 멤버십을 보지 않으므로 나간 공간·지운 공간의 결제도 내가 결제한
 * 것이면 보이고(공간 이름은 결제 때의 스냅샷), 남이 결제한 것은 같은 공간이라도 보이지 않는다.
 */
@Service
class GetMyBillingPaymentsService(
    private val attempts: PaymentAttemptRepository,
    private val view: BillingPaymentViewHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String): List<BillingPaymentDetail> =
        attempts.findAllByPayerUserId(userId, MAX_ITEMS).map { view.detailOf(it, userId) }

    companion object {
        /** 화면 한 장. 넘치면 페이지를 더한다(지금은 월 1건이라 넉넉하다). */
        const val MAX_ITEMS = 100
    }
}
