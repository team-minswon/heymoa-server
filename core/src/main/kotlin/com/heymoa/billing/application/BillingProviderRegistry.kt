package com.heymoa.billing.application

import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.shared.infra.BillingProperties
import org.springframework.stereotype.Component

@Component
class BillingProviderRegistry(ports: List<BillingProviderPort>, private val properties: BillingProperties) {
    private val byProvider: Map<BillingProvider, BillingProviderPort> = ports.associateBy { it.provider }

    init {
        require(byProvider.size == ports.size) { "같은 provider 의 어댑터가 둘입니다: ${ports.map { it.provider }}" }
    }

    fun portFor(scope: ProviderScope): BillingProviderPort =
        checkNotNull(byProvider[scope.provider]) { "PG 어댑터가 없습니다: provider=${scope.provider}" }

    fun contractScopeFor(provider: BillingProvider): ProviderScope? = byProvider[provider]?.merchantScope

    fun sellable(workspaceId: String): Boolean =
        properties.enforces(workspaceId) && contractScopeFor(properties.defaultProvider) != null

    fun testPaymentNoticeFor(scope: ProviderScope): TestPaymentNotice? =
        byProvider[scope.provider]?.testPaymentNotice(scope)
}
