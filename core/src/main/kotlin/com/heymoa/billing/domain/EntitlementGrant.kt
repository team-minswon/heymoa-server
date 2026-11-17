package com.heymoa.billing.domain

import java.time.Instant
import java.time.YearMonth

class EntitlementGrant private constructor(
    val id: String?,
    val subscriptionId: String,
    val sourceKind: GrantSourceKind,
    val sourceKey: String,
    val sourcePaymentAttemptId: String?,
    val startsAt: Instant,
    val endsAt: Instant,
    val recordingAllowanceMs: Long?,
    val policyVersion: String,
    status: GrantStatus,
    revokedAt: Instant?,
    val createdAt: Instant?,
) {
    var status: GrantStatus = status
        private set
    var revokedAt: Instant? = revokedAt
        private set

    init {
        require(sourceKey.length in 1..MAX_SOURCE_KEY_LENGTH)
        require(recordingAllowanceMs == null || recordingAllowanceMs >= 0)
        require(recordingAllowanceMs != null || sourceKind.paidLike) { "무제한 제공량은 PAID·RENEWAL_PENDING 만입니다" }
        require(sourceKind != GrantSourceKind.FREE || (recordingAllowanceMs ?: 0) > 0) { "FREE 지급은 양수 제공량이 있어야 합니다" }
        require(startsAt < endsAt) { "지급 기간의 시작이 끝보다 앞서야 합니다" }
        require(
            sourceKind != GrantSourceKind.PAID || (sourcePaymentAttemptId != null && (recordingAllowanceMs ?: 1) > 0),
        ) {
            "PAID 지급은 원 승인이 있어야 하고 제공량은 무제한(null)이거나 양수입니다"
        }
        require((status == GrantStatus.REVOKED) == (revokedAt != null))
    }

    fun revoke(at: Instant) {
        check(status.canTransitionTo(GrantStatus.REVOKED)) { "이미 회수된 지급입니다: grantId=$id" }
        status = GrantStatus.REVOKED
        revokedAt = at
    }

    companion object {
        const val MAX_SOURCE_KEY_LENGTH = 128

        fun paid(
            subscriptionId: String,
            attemptId: String,
            period: BillingPeriod,
            recordingAllowanceMs: Long?,
            policyVersion: String,
        ): EntitlementGrant = EntitlementGrant(
            null, subscriptionId, GrantSourceKind.PAID, attemptId, attemptId, period.start, period.end,
            recordingAllowanceMs, policyVersion, GrantStatus.ACTIVE, null, null,
        )

        fun renewalPending(
            subscriptionId: String,
            renewalCycleId: String,
            scheduledPeriod: BillingPeriod,
        ): EntitlementGrant = EntitlementGrant(
            null, subscriptionId, GrantSourceKind.RENEWAL_PENDING,
            renewalPendingSourceKey(
                renewalCycleId,
            ),
            null, scheduledPeriod.start,
            scheduledPeriod.end, null, RENEWAL_PENDING_POLICY_VERSION, GrantStatus.ACTIVE, null, null,
        )

        fun renewalPendingSourceKey(renewalCycleId: String): String = "RENEWAL_PENDING:$renewalCycleId"

        const val RENEWAL_PENDING_POLICY_VERSION = "RENEWAL_PENDING_V1"

        fun free(
            subscriptionId: String,
            month: YearMonth,
            period: BillingPeriod,
            recordingAllowanceMs: Long,
            policyVersion: String,
        ): EntitlementGrant = EntitlementGrant(
            null, subscriptionId, GrantSourceKind.FREE, "FREE:$month", null, period.start, period.end,
            recordingAllowanceMs, policyVersion, GrantStatus.ACTIVE, null, null,
        )

        fun restore(
            id: String,
            subscriptionId: String,
            sourceKind: GrantSourceKind,
            sourceKey: String,
            sourcePaymentAttemptId: String?,
            startsAt: Instant,
            endsAt: Instant,
            recordingAllowanceMs: Long?,
            policyVersion: String,
            status: GrantStatus,
            revokedAt: Instant?,
            createdAt: Instant,
        ): EntitlementGrant = EntitlementGrant(
            id, subscriptionId, sourceKind, sourceKey, sourcePaymentAttemptId, startsAt, endsAt, recordingAllowanceMs,
            policyVersion, status, revokedAt, createdAt,
        )
    }
}
