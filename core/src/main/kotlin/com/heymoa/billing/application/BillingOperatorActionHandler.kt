package com.heymoa.billing.application

import com.heymoa.billing.application.exception.BillingRequestKeyConflictException
import com.heymoa.billing.domain.BillingOperatorAction
import org.springframework.stereotype.Component

@Component
class BillingOperatorActionHandler(private val actions: BillingOperatorActionRepository) {
    fun replay(candidate: BillingOperatorAction): BillingOperatorAction? {
        val previous = actions.findByRequestKey(candidate.operatorUserId, candidate.requestKey) ?: return null
        if (!previous.sameRequestAs(candidate)) throw BillingRequestKeyConflictException()
        return previous
    }

    fun record(candidate: BillingOperatorAction): BillingOperatorAction = actions.save(candidate)
}
