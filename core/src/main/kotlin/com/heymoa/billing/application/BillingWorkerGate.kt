package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.springframework.stereotype.Component

@Component
class BillingWorkerGate(private val properties: BillingProperties, private val subscriptions: SubscriptionRepository) {
    @Volatile
    private var rootSeen = false

    fun isOpen(): Boolean {
        if (rootSeen || properties.enforcedWorkspaceIds.isNotEmpty()) return true
        rootSeen = subscriptions.existsAny()
        return rootSeen
    }
}
