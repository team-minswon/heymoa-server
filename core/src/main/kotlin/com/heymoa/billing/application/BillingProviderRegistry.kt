package com.heymoa.billing.application

import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.shared.infra.BillingProperties
import org.springframework.stereotype.Component

/**
 * contract 의 scope 로 PG 어댑터를 고른다. 과거 승인·조회·취소는 root 의 현재 계약이 아니라 **원 contract 의 scope** 로 부른다.
 * 어댑터가 없는 provider 는 배선 오류다(설정이 그 provider 로 contract 를 만들게 두면 안 된다).
 */
@Component
class BillingProviderRegistry(ports: List<BillingProviderPort>, private val properties: BillingProperties) {
    private val byProvider: Map<BillingProvider, BillingProviderPort> = ports.associateBy { it.provider }

    init {
        require(byProvider.size == ports.size) { "같은 provider 의 어댑터가 둘입니다: ${ports.map { it.provider }}" }
    }

    fun portFor(scope: ProviderScope): BillingProviderPort =
        checkNotNull(byProvider[scope.provider]) { "PG 어댑터가 없습니다: provider=${scope.provider}" }

    /** 새 contract 의 scope. 어댑터가 없거나 상점을 선언하지 않았으면 null 이다. */
    fun contractScopeFor(provider: BillingProvider): ProviderScope? = byProvider[provider]?.merchantScope

    /**
     * 이 공간에서 Pro 를 팔 수 있는가 — 집행 대상이고 기본 공급자(`billing.default-provider`)가 계약 범위를 선언했다. 구매 버튼·구매 시작·
     * 사용량 집행(조회의 `enforced`·녹음 한도)이 모두 이것 하나를 본다. 결제가 열리기 전에는 Free 한도로 막지 않는다. 이미 생긴 구독의
     * 조회·해지·환불·갱신·worker 는 이것으로 막지 않는다.
     */
    fun sellable(workspaceId: String): Boolean =
        properties.enforces(workspaceId) && contractScopeFor(properties.defaultProvider) != null

    /** 그 scope 의 어댑터가 선언한 시험 결제 안내. 어댑터가 없으면 null 이다. */
    fun testPaymentNoticeFor(scope: ProviderScope): TestPaymentNotice? =
        byProvider[scope.provider]?.testPaymentNotice(scope)
}
