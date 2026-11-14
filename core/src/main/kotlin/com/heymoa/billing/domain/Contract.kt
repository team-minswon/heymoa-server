package com.heymoa.billing.domain

import java.time.Instant

/**
 * root 와 PG 상점의 불변 연결(`billing_contracts`). [scope] 는 생성 뒤 바뀌지 않는다. root 가 지금 쓰는 계약은 root 의 `activeContractId`
 * 하나이고, 미정산이 없는 Free·종료 root 가 새 구매를 시작할 때 어댑터의 상점·모드가 다르면 새 계약이 붙는다(D04 8번 — 옛 계약과 그 거래는
 * 그대로 남는다).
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
