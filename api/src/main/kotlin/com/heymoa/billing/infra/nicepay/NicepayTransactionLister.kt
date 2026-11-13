package com.heymoa.billing.infra.nicepay

import com.heymoa.billing.application.BillingTransactionListPort
import com.heymoa.billing.application.TransactionDayResult
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.shared.domain.BillingProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression
import org.springframework.stereotype.Component
import java.time.LocalDate

/**
 * 나이스페이 거래 목록 포트(APP-1561). 호출은 [NicepayBillingProvider.listTransactions] 에 있다(나이스페이 호출은 그 파일 하나).
 * 거래 목록 주소가 공식 문서에 없어 `billing.nicepay.transaction-list=true` 일 때만 켠다 — 공통 기본은 꺼짐, prod 프로필 기본은 켜짐
 * (`BILLING_NICEPAY_TRANSACTION_LIST=false` 로 끈다). 목록은 발견용이고 확정은 단건 조회라([com.heymoa.billing.application.ApplyRemoteTransactionsHandler])
 * 목록이 틀려도 그것만으로 효과가 나지 않는다. 꺼져 있으면 수집이 나이스페이 상점을 건너뛴다.
 */
@Component
@ConditionalOnExpression("'\${billing.nicepay.client-key:}' != '' and \${billing.nicepay.transaction-list:false}")
class NicepayTransactionLister(private val nicepay: NicepayBillingProvider) : BillingTransactionListPort {
    override val provider = BillingProvider.NICEPAY

    override val merchantScope: ProviderScope get() = nicepay.merchantScope

    override fun listTransactions(scope: ProviderScope, day: LocalDate): TransactionDayResult =
        nicepay.listTransactions(scope, day)
}
