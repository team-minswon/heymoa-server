package com.heymoa.billing.domain

import java.time.Instant

class Contract private constructor(
    val id: String?,
    val subscriptionId: String,
    val scope: ProviderScope,
    val createdAt: Instant?,
) {
    companion object {
        fun connect(subscriptionId: String, scope: ProviderScope): Contract =
            Contract(null, subscriptionId, scope, null)

        fun restore(id: String, subscriptionId: String, scope: ProviderScope, createdAt: Instant): Contract =
            Contract(id, subscriptionId, scope, createdAt)
    }
}
