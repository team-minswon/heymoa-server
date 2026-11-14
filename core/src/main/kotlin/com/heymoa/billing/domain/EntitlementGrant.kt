package com.heymoa.billing.domain

import java.time.Instant
import java.time.YearMonth

/**
 * 녹음 권한 지급(`billing_entitlement_grants`). 권한은 구독 상태 문자열이 아니라 이 행으로 판정한다.
 * 만료는 UPDATE 하지 않는다 — [isEffectiveAt] 이 `[startsAt, endsAt)` 로 본다(RENEWAL_PENDING 은 예외: [renewalPending]).
 * (root, 출처 종류, 출처 키) 가 유일해 Free 월 지급을 다시 실행해도 한 번이다. PAID 는 원 승인 시도 하나에 하나다.
 */
class EntitlementGrant private constructor(
    val id: String?,
    val subscriptionId: String,
    val sourceKind: GrantSourceKind,
    val sourceKey: String,
    val sourcePaymentAttemptId: String?,
    val startsAt: Instant,
    val endsAt: Instant,
    /** 녹음 제공량(ms). **null 이면 무제한**이고 PAID·RENEWAL_PENDING 만 허용한다. FREE 는 양수여야 한다. */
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

    fun isEffectiveAt(at: Instant): Boolean = status == GrantStatus.ACTIVE && at >= startsAt && at < endsAt

    /** 환불 결과 TX 가 연결된 PAID 만 회수한다. 과거 지급 사실은 지우지 않는다. */
    fun revoke(at: Instant) {
        check(status.canTransitionTo(GrantStatus.REVOKED)) { "이미 회수된 지급입니다: grantId=$id" }
        status = GrantStatus.REVOKED
        revokedAt = at
    }

    companion object {
        /** DB `source_key VARCHAR(128)` 과 같다. */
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

        /**
         * 갱신 승인의 결과를 기다리는 동안의 지급(무제한). 출처 키가 갱신 cycle(`RENEWAL_PENDING:{cycleId}`)이라 한 갱신에 한 번이다.
         * 유효한지는 끝 시각이 아니라 **그 cycle 이 OPEN 인가**로 본다(유효 지급 조회) — 결과를 모르는 동안은 끝 시각이 지나도 꺼지지 않는다. 끝 시각은 NOT NULL 을
         * 채우는 값으로 예정 기간의 끝을 둔다.
         */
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

        /** Free 달력월 지급. 출처 키가 달(`FREE:2026-11`)이라 같은 달을 두 번 주지 않는다. */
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
