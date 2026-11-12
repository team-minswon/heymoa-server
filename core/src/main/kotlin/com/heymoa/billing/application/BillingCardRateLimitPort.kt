package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties

/** 카드 제출(PG 발급 호출) 시도를 사용자·공간마다 인스턴스 사이에서도 정확히 센다. 훔친 카드 대량 시험(card testing)을 막는다. */
interface BillingCardRateLimitPort {
    /**
     * [userId]·[workspaceId] 의 시도를 하나씩 더한다. 둘 다 [limit] 안이면 null, 아니면 넘은 쪽(`user`·`workspace`)을 돌려주고 이번에
     * 더한 것을 되돌린다 — 거절된 제출은 PG 를 부르지 않았으므로 세지 않는다.
     */
    fun tryAcquire(userId: String, workspaceId: String, limit: BillingProperties.CardAttempt): String?
}
