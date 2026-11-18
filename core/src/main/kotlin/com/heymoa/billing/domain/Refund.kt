package com.heymoa.billing.domain

import java.time.Instant

class Refund private constructor(
    val id: String?,
    val subscriptionId: String,
    val contractId: String,
    val paymentAttemptId: String,
    val scope: ProviderScope,
    val amountKrw: Long,
    val origin: RefundOrigin,
    val idempotencyKey: String?,
    val reasonCode: String,
    val requestedByUserId: String?,
    val reasonNote: String?,
    status: RefundStatus,
    remoteTransactionKey: String?,
    claimGeneration: Long,
    firstDispatchedAt: Instant?,
    nextAttemptAt: Instant?,
    leaseUntil: Instant?,
    completedAt: Instant?,
    requiresManualReview: Boolean,
    errorCode: String?,
    val createdAt: Instant?,
) {
    var status: RefundStatus = status
        private set
    var remoteTransactionKey: String? = remoteTransactionKey
        private set
    var claimGeneration: Long = claimGeneration
        private set
    var firstDispatchedAt: Instant? = firstDispatchedAt
        private set
    var nextAttemptAt: Instant? = nextAttemptAt
        private set
    var leaseUntil: Instant? = leaseUntil
        private set
    var completedAt: Instant? = completedAt
        private set

    var requiresManualReview: Boolean = requiresManualReview
        private set
    var errorCode: String? = errorCode
        private set

    init {
        require(amountKrw > 0)
        require(status != RefundStatus.SUCCEEDED || (remoteTransactionKey != null && completedAt != null))
        require(status != RefundStatus.PROCESSING || leaseUntil != null)
        require(origin != RefundOrigin.COMPENSATION || (requestedByUserId == null && idempotencyKey != null))
        require(origin != RefundOrigin.OPERATOR || (requestedByUserId != null && idempotencyKey != null))
        require(reasonNote == null || reasonNote.length <= MAX_REASON_NOTE_LENGTH) { "환불 사유가 너무 깁니다" }
    }

    fun claim(leaseUntil: Instant) {
        if (status != RefundStatus.PROCESSING) moveTo(RefundStatus.PROCESSING)
        claimGeneration++
        this.leaseUntil = leaseUntil
    }

    fun recordDispatch(at: Instant) {
        check(status == RefundStatus.PROCESSING) { "집지 않은 환불을 보낼 수 없습니다: status=$status, refundId=$id" }
        if (firstDispatchedAt != null) return
        firstDispatchedAt = at
    }

    fun succeed(transactionKey: String, at: Instant) {
        moveTo(RefundStatus.SUCCEEDED)
        remoteTransactionKey = transactionKey
        completedAt = at
        errorCode = null
        requiresManualReview = false
        release()
    }

    fun reject(errorCode: String, at: Instant) {
        moveTo(RefundStatus.FAILED)
        this.errorCode = errorCode
        completedAt = at
        requiresManualReview = true
        release()
    }

    fun markUnknown(nextCheckAt: Instant, errorCode: String?) {
        moveTo(RefundStatus.UNKNOWN)
        this.errorCode = errorCode
        nextAttemptAt = nextCheckAt
        leaseUntil = null
    }

    fun flagManualReview(code: String? = null) {
        requiresManualReview = true
        if (code != null) errorCode = code
    }

    fun confirmByOperator() {
        check(status == RefundStatus.SUCCEEDED || status == RefundStatus.FAILED) {
            "확정되지 않은 환불의 수동 확인은 운영자가 끝낼 수 없습니다: status=$status, refundId=$id"
        }
        requiresManualReview = false
    }

    private fun release() {
        nextAttemptAt = null
        leaseUntil = null
    }

    private fun moveTo(next: RefundStatus) {
        check(status.canTransitionTo(next)) { "환불 상태 전이가 허용되지 않습니다: $status -> $next, refundId=$id" }
        status = next
    }

    companion object {
        fun compensation(attempt: PaymentAttempt, idempotencyKey: String, reasonCode: String, runAt: Instant): Refund {
            checkApproved(attempt)
            return Refund(
                id = null,
                subscriptionId = attempt.subscriptionId,
                contractId = attempt.contractId,
                paymentAttemptId = requireNotNull(attempt.id) { "저장되지 않은 승인 시도입니다" },
                scope = attempt.scope,
                amountKrw = attempt.amountKrw,
                origin = RefundOrigin.COMPENSATION,
                idempotencyKey = idempotencyKey,
                reasonCode = reasonCode,
                requestedByUserId = null,
                reasonNote = null,
                status = RefundStatus.PENDING,
                remoteTransactionKey = null,
                claimGeneration = 0,
                firstDispatchedAt = null,
                nextAttemptAt = runAt,
                leaseUntil = null,
                completedAt = null,
                requiresManualReview = false,
                errorCode = null,
                createdAt = null,
            )
        }

        fun operator(
            attempt: PaymentAttempt,
            requestedByUserId: String,
            reasonNote: String,
            idempotencyKey: String,
            runAt: Instant,
        ): Refund {
            check(attempt.status == AttemptStatus.SUCCEEDED) { "승인되지 않은 시도는 환불할 수 없습니다: attemptId=${attempt.id}" }
            return Refund(
                id = null,
                subscriptionId = attempt.subscriptionId,
                contractId = attempt.contractId,
                paymentAttemptId = requireNotNull(attempt.id) { "저장되지 않은 승인 시도입니다" },
                scope = attempt.scope,
                amountKrw = attempt.amountKrw,
                origin = RefundOrigin.OPERATOR,
                idempotencyKey = idempotencyKey,
                reasonCode = USER_REQUESTED,
                requestedByUserId = requestedByUserId,
                reasonNote = reasonNote,
                status = RefundStatus.PENDING,
                remoteTransactionKey = null,
                claimGeneration = 0,
                firstDispatchedAt = null,
                nextAttemptAt = runAt,
                leaseUntil = null,
                completedAt = null,
                requiresManualReview = false,
                errorCode = null,
                createdAt = null,
            )
        }

        fun reconciliation(attempt: PaymentAttempt, transactionKey: String, canceledAt: Instant): Refund {
            checkApproved(attempt)
            return Refund(
                id = null,
                subscriptionId = attempt.subscriptionId,
                contractId = attempt.contractId,
                paymentAttemptId = requireNotNull(attempt.id) { "저장되지 않은 승인 시도입니다" },
                scope = attempt.scope,
                amountKrw = attempt.amountKrw,
                origin = RefundOrigin.RECONCILIATION,
                idempotencyKey = null,
                reasonCode = EXTERNAL_CANCEL,
                requestedByUserId = null,
                reasonNote = null,
                status = RefundStatus.SUCCEEDED,
                remoteTransactionKey = transactionKey,
                claimGeneration = 0,
                firstDispatchedAt = null,
                nextAttemptAt = null,
                leaseUntil = null,
                completedAt = canceledAt,
                requiresManualReview = false,
                errorCode = null,
                createdAt = null,
            )
        }

        private fun checkApproved(attempt: PaymentAttempt) =
            check(attempt.paymentKey != null && attempt.approvedAt != null) {
                "승인 사실이 없는 시도는 환불할 수 없습니다: attemptId=${attempt.id}"
            }

        const val USER_REQUESTED = "USER_REQUESTED"
        const val EXTERNAL_CANCEL = "EXTERNAL_CANCEL"

        const val MAX_IDEMPOTENCY_KEY_LENGTH = 300

        const val MAX_REASON_NOTE_LENGTH = 500

        fun restore(
            id: String,
            subscriptionId: String,
            contractId: String,
            paymentAttemptId: String,
            scope: ProviderScope,
            amountKrw: Long,
            origin: RefundOrigin,
            idempotencyKey: String?,
            reasonCode: String,
            requestedByUserId: String?,
            reasonNote: String?,
            status: RefundStatus,
            remoteTransactionKey: String?,
            claimGeneration: Long,
            firstDispatchedAt: Instant?,
            nextAttemptAt: Instant?,
            leaseUntil: Instant?,
            completedAt: Instant?,
            requiresManualReview: Boolean,
            errorCode: String?,
            createdAt: Instant,
        ): Refund = Refund(
            id, subscriptionId, contractId, paymentAttemptId, scope, amountKrw, origin, idempotencyKey, reasonCode,
            requestedByUserId, reasonNote, status, remoteTransactionKey, claimGeneration, firstDispatchedAt,
            nextAttemptAt, leaseUntil, completedAt, requiresManualReview, errorCode, createdAt,
        )
    }
}
