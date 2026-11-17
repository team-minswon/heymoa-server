package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties

interface BillingCardRateLimitPort {
    /** 둘 다 [limit] 안이면 null, 아니면 넘은 쪽(`user`·`workspace`)을 돌려주고 이번에 더한 것을 되돌립니다. */
    fun tryAcquire(userId: String, workspaceId: String, limit: BillingProperties.CardAttempt): String?
}
