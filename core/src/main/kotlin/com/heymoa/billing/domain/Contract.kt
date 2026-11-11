package com.heymoa.billing.domain

import java.time.Instant

/**
 * root 와 PG 상점의 불변 연결(`billing_contracts`). [scope] 는 생성 뒤 바뀌지 않는다. root 당 하나다 — PG 를 바꾸는 경로는 아직 없다.
 */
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
