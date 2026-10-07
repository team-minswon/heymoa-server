package com.heymoa.proposal.application

/** 제안 릴레이가 한 번에 하나만 돌게 하는 잠금. 구현은 infra/persistence 의 `PostgresAdvisoryRelayLease` 다. */
interface RelayLeasePort {
    /** 잠금을 얻으면 [block] 의 결과를, 못 얻으면 null 을 돌려준다. */
    fun <T> tryHold(block: () -> T): T?
}
