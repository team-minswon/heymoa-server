package com.heymoa.billing.application

import com.heymoa.billing.domain.ProviderScope
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.shared.infra.BillingProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

/** 판매 가능은 집행 대상이면서 기본 공급자가 계약 범위를 선언한 것이다. 둘 중 하나만으로는 팔지 않는다. */
class BillingProviderRegistryTest :
    DescribeSpec({
        val nicepay = mockk<BillingProviderPort> {
            every { provider } returns BillingProvider.NICEPAY
            every { merchantScope } returns ProviderScope(BillingProvider.NICEPAY, BillingMode.TEST, "client")
        }
        val listed = BillingProperties(enforcedWorkspaceIds = setOf("W"), defaultProvider = BillingProvider.NICEPAY)

        it("집행 목록이 비면 어댑터가 있어도 팔지 않는다") {
            BillingProviderRegistry(
                listOf(nicepay),
                listed.copy(enforcedWorkspaceIds = emptySet()),
            ).sellable("W") shouldBe
                false
        }

        it("집행 목록에 있어도 기본 공급자의 어댑터가 없으면 팔지 않는다") {
            BillingProviderRegistry(emptyList(), listed).sellable("W") shouldBe false
            BillingProviderRegistry(listOf(nicepay), listed.copy(defaultProvider = BillingProvider.FAKE))
                .sellable("W") shouldBe false
        }

        it("집행 대상이고 기본 공급자가 계약 범위를 선언하면 판다") {
            val registry = BillingProviderRegistry(listOf(nicepay), listed)

            registry.sellable("W") shouldBe true
            registry.sellable("OTHER") shouldBe false
        }
    })
