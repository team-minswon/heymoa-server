package com.heymoa.billing.application

import com.heymoa.billing.application.exception.BillingRequestKeyConflictException
import com.heymoa.billing.domain.BillingOperatorAction
import org.springframework.stereotype.Component

/**
 * 운영 명령(APP-1576)의 멱등과 감사 기록. 상태를 바꾸는 명령은 효과를 낸 **같은 TX** 에서 [record] 한다 — 기록이 실패하면 효과도 롤백된다.
 * 같은 운영자·같은 requestKey 의 앞 기록이 있으면 같은 내용일 때 그 줄을, 다르면 409 다.
 */
@Component
class BillingOperatorActionHandler(private val actions: BillingOperatorActionRepository) {
    fun replay(candidate: BillingOperatorAction): BillingOperatorAction? {
        val previous = actions.findByRequestKey(candidate.operatorUserId, candidate.requestKey) ?: return null
        if (!previous.sameRequestAs(candidate)) throw BillingRequestKeyConflictException()
        return previous
    }

    fun record(candidate: BillingOperatorAction): BillingOperatorAction = actions.save(candidate)
}
