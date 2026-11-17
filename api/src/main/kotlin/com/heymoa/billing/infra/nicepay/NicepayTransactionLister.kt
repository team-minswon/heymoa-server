package com.heymoa.billing.infra.nicepay

import com.heymoa.billing.application.BillingTransactionListPort
import com.heymoa.billing.application.TransactionDayResult
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.shared.domain.BillingProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression
import org.springframework.stereotype.Component
import java.time.LocalDate

/** 거래 목록 주소가 나이스페이 공식 문서에 없어 `billing.nicepay.transaction-list=true` 일 때만 켭니다. 목록은 발견용이고 확정은 단건 조회입니다. */
@Component
@ConditionalOnExpression("'\${billing.nicepay.client-key:}' != '' and \${billing.nicepay.transaction-list:false}")
class NicepayTransactionLister(private val nicepay: NicepayBillingProvider) : BillingTransactionListPort {
    override val provider = BillingProvider.NICEPAY

    override val merchantScope: ProviderScope get() = nicepay.merchantScope

    override fun listTransactions(scope: ProviderScope, day: LocalDate): TransactionDayResult =
        nicepay.listTransactions(scope, day)
}
