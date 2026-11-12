package com.heymoa.billing.application

import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.shared.domain.BillingProvider
import org.springframework.stereotype.Component

/**
 * contract 의 scope 로 PG 어댑터를 고른다. 과거 승인·조회·취소는 root 의 현재 계약이 아니라 **원 contract 의 scope** 로 부른다.
 * 어댑터가 없는 provider 는 배선 오류다(설정이 그 provider 로 contract 를 만들게 두면 안 된다).
 */
@Component
class BillingProviderRegistry(ports: List<BillingProviderPort>) {
    private val byProvider: Map<BillingProvider, BillingProviderPort> = ports.associateBy { it.provider }

    init {
        require(byProvider.size == ports.size) { "같은 provider 의 어댑터가 둘입니다: ${ports.map { it.provider }}" }
    }

    fun portFor(scope: ProviderScope): BillingProviderPort =
        checkNotNull(byProvider[scope.provider]) { "PG 어댑터가 없습니다: provider=${scope.provider}" }

    /** 새 contract 의 scope. 어댑터가 없거나 상점을 선언하지 않았으면 null 이다. */
    fun contractScopeFor(provider: BillingProvider): ProviderScope? = byProvider[provider]?.merchantScope

    /** 그 scope 의 어댑터가 선언한 시험 결제 안내. 어댑터가 없으면 null 이다. */
    fun testPaymentNoticeFor(scope: ProviderScope): TestPaymentNotice? =
        byProvider[scope.provider]?.testPaymentNotice(scope)
}
