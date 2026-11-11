package com.heymoa.billing.domain

import java.time.Instant

/**
 * root 와 PG 상점의 불변 연결(`billing_contracts`). [scope] 는 생성 뒤 바뀌지 않고, PG 를 바꾸려면 이 계약을 RETIRED 로 두고 새 계약을
 * 만든다. root 당 ACTIVE 하나다.
 */
class Contract private constructor(
    val id: String?,
    val subscriptionId: String,
    val scope: ProviderScope,
    status: ContractStatus,
    retiredAt: Instant?,
    val createdAt: Instant?,
) {
    var status: ContractStatus = status
        private set
    var retiredAt: Instant? = retiredAt
        private set

    init {
        require((status == ContractStatus.RETIRED) == (retiredAt != null)) { "RETIRED 와 retiredAt 은 함께입니다" }
    }

    fun retire(at: Instant) {
        check(status.canTransitionTo(ContractStatus.RETIRED)) { "계약 상태 전이가 허용되지 않습니다: $status, contractId=$id" }
        status = ContractStatus.RETIRED
        retiredAt = at
    }

    companion object {
        fun connect(subscriptionId: String, scope: ProviderScope): Contract =
            Contract(null, subscriptionId, scope, ContractStatus.ACTIVE, null, null)

        fun restore(
            id: String,
            subscriptionId: String,
            scope: ProviderScope,
            status: ContractStatus,
            retiredAt: Instant?,
            createdAt: Instant,
        ): Contract = Contract(id, subscriptionId, scope, status, retiredAt, createdAt)
    }
}
