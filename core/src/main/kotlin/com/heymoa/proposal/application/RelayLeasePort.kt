package com.heymoa.proposal.application

interface RelayLeasePort {
    /** 잠금을 얻으면 [block] 의 결과를, 못 얻으면 null 을 돌려줍니다. */
    fun <T> tryHold(block: () -> T): T?
}
