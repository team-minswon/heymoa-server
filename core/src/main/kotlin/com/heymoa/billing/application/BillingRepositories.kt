package com.heymoa.billing.application

import com.heymoa.billing.domain.BillingCommand
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.Contract
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.PaymentMethod
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.Subscription
import java.time.Instant

/*
 * 결제 저장소 공통 규약입니다. `save` 는 그 자리에서 flush 합니다(부분 UNIQUE 에 걸리지 않게 UPDATE 가 INSERT 보다 먼저 나가야 합니다).
 * `…ForUpdate` 는 잠근 뒤의 DB 상태를 돌려줍니다. 잠그기 전에는 엔티티를 올리지 않는 식별자 조회를 씁니다.
 */
data class AttemptRef(val subscriptionId: String, val cycleId: String)

interface SubscriptionRepository {
    fun save(subscription: Subscription): Subscription

    fun findById(id: String): Subscription?

    fun findByWorkspaceId(workspaceId: String): Subscription?

    fun findByWorkspaceIdForUpdate(workspaceId: String): Subscription?

    fun findByIdForUpdate(id: String): Subscription?

    fun findRenewalDueIds(now: Instant, overdueBefore: Instant, policyVersion: String, limit: Int): List<String>

    fun existsAny(): Boolean
}

interface ContractRepository {
    fun save(contract: Contract): Contract

    fun findById(id: String): Contract?
}

interface CycleRepository {
    fun save(cycle: Cycle): Cycle

    fun findById(id: String): Cycle?

    fun findByIdForUpdate(id: String): Cycle?

    fun findOpenBySubscriptionId(subscriptionId: String): Cycle?

    fun findOpenBySubscriptionIdForUpdate(subscriptionId: String): Cycle?
}

interface PaymentAttemptRepository {
    fun save(attempt: PaymentAttempt): PaymentAttempt

    fun findById(id: String): PaymentAttempt?

    fun findRefById(id: String): AttemptRef?

    fun findByIdForUpdate(id: String): PaymentAttempt?

    fun findAllByCycleId(cycleId: String): List<PaymentAttempt>

    fun existsUnsettledBySubscriptionId(subscriptionId: String, includeManualReview: Boolean = true): Boolean

    fun rebindUndispatched(attempt: PaymentAttempt, method: PaymentMethod): PaymentAttempt

    fun findAllByPayerUserId(userId: String, limit: Int): List<PaymentAttempt>

    fun findAllBySubscriptionId(subscriptionId: String, limit: Int): List<PaymentAttempt>

    fun claimDue(now: Instant, leaseUntil: Instant, limit: Int): List<PaymentAttempt>

    fun claimRecoverable(now: Instant, leaseUntil: Instant, limit: Int): List<PaymentAttempt>
}

data class RefundRef(val subscriptionId: String, val paymentAttemptId: String)

interface RefundRepository {
    fun save(refund: Refund): Refund

    fun findById(id: String): Refund?

    fun findRefById(id: String): RefundRef?

    fun findByIdForUpdate(id: String): Refund?

    fun findEffectSlotByAttemptId(attemptId: String): Refund?

    fun findLatestByAttemptId(attemptId: String): Refund?

    fun findLatestBySubscriptionId(subscriptionId: String): Refund?

    fun claimDue(now: Instant, leaseUntil: Instant, limit: Int): List<Refund>

    fun claimRecoverable(now: Instant, leaseUntil: Instant, limit: Int): List<Refund>
}

interface PaymentMethodRepository {
    fun save(method: PaymentMethod): PaymentMethod

    fun findById(id: String): PaymentMethod?

    fun findActiveBySubscriptionId(subscriptionId: String): PaymentMethod?

    fun maxMethodVersion(subscriptionId: String): Long

    fun findByIdForUpdate(id: String): PaymentMethod?

    fun findAllBySubscriptionId(subscriptionId: String): List<PaymentMethod>

    fun findKeyDeletionDueIds(now: Instant, limit: Int): List<String>
}

interface SetupRepository {
    fun save(setup: Setup): Setup

    fun findById(id: String): Setup?

    fun findSubscriptionIdById(id: String): String?

    fun findByIdForUpdate(id: String): Setup?

    fun findInProgressBySubscriptionId(subscriptionId: String): Setup?

    fun findExpiredBeforeStartIds(now: Instant, limit: Int): List<String>

    fun findAbandonedIssuingIds(now: Instant, limit: Int): List<String>
}

interface BillingCommandRepository {
    fun save(command: BillingCommand): BillingCommand

    fun find(
        actorUserId: String,
        subscriptionId: String,
        operation: BillingOperation,
        requestKey: String,
    ): BillingCommand?
}

interface EntitlementGrantRepository {
    fun save(grant: EntitlementGrant): EntitlementGrant

    fun findEffective(subscriptionId: String, at: Instant): List<EntitlementGrant>

    fun findBySourcePaymentAttemptId(attemptId: String): EntitlementGrant?

    fun findBySource(subscriptionId: String, sourceKind: GrantSourceKind, sourceKey: String): EntitlementGrant?

    fun revokeRenewalPending(subscriptionId: String, renewalCycleId: String, at: Instant) {
        val key = EntitlementGrant.renewalPendingSourceKey(renewalCycleId)
        findBySource(subscriptionId, GrantSourceKind.RENEWAL_PENDING, key)
            ?.takeIf { it.status == GrantStatus.ACTIVE }
            ?.let { save(it.apply { revoke(at) }) }
    }
}
