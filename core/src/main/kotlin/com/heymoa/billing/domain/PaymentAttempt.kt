package com.heymoa.billing.domain

import java.time.Instant

class PaymentAttempt private constructor(
    val id: String?,
    val subscriptionId: String,
    val cycleId: String,
    val contractId: String,
    val scope: ProviderScope,
    val paymentMethodId: String,
    val methodVersion: Long,
    val attemptNumber: Int,
    val orderId: String,
    val amountKrw: Long,
    val currency: String,
    val orderName: String,
    val chargeGenerationSnapshot: Long,
    status: AttemptStatus,
    paymentKey: String?,
    approvedAt: Instant?,
    claimGeneration: Long,
    firstDispatchedAt: Instant?,
    completedAt: Instant?,
    nextAttemptAt: Instant?,
    leaseUntil: Instant?,
    requiresManualReview: Boolean,
    errorCode: String?,
    val createdAt: Instant?,
    receiptUrl: String?,
    netCancelRequestedAt: Instant?,
    resentAt: Instant?,
) {
    var status: AttemptStatus = status
        private set
    var paymentKey: String? = paymentKey
        private set

    var approvedAt: Instant? = approvedAt
        private set
    var claimGeneration: Long = claimGeneration
        private set
    var firstDispatchedAt: Instant? = firstDispatchedAt
        private set
    var completedAt: Instant? = completedAt
        private set
    var nextAttemptAt: Instant? = nextAttemptAt
        private set
    var leaseUntil: Instant? = leaseUntil
        private set

    var requiresManualReview: Boolean = requiresManualReview
        private set
    var errorCode: String? = errorCode
        private set

    var receiptUrl: String? = receiptUrl
        private set

    var netCancelRequestedAt: Instant? = netCancelRequestedAt
        private set

    var resentAt: Instant? = resentAt
        private set

    init {
        require(attemptNumber >= 1 && amountKrw > 0)
        require(orderId.length in 1..MAX_ORDER_ID_LENGTH) { "orderId 는 1..$MAX_ORDER_ID_LENGTH 자입니다" }
        require(status != AttemptStatus.SUCCEEDED || (paymentKey != null && approvedAt != null && completedAt != null))
        require(status != AttemptStatus.PROCESSING || leaseUntil != null)
    }

    fun claim(leaseUntil: Instant) {
        if (status != AttemptStatus.PROCESSING) moveTo(AttemptStatus.PROCESSING)
        claimGeneration++
        this.leaseUntil = leaseUntil
    }

    fun recordDispatch(at: Instant) {
        check(status == AttemptStatus.PROCESSING) { "집지 않은 시도를 보낼 수 없습니다: status=$status, attemptId=$id" }
        check(firstDispatchedAt == null) { "이미 보낸 승인 시도는 다시 보내지 않습니다: attemptId=$id" }
        firstDispatchedAt = at
    }

    fun returnUndispatched(at: Instant) {
        check(firstDispatchedAt != null) { "보내지 않은 시도는 되돌릴 전송 기록이 없습니다: attemptId=$id" }
        moveTo(AttemptStatus.PENDING)
        firstDispatchedAt = null
        nextAttemptAt = nextAttemptAt ?: at
        leaseUntil = null
    }

    fun deferUndispatched() {
        check(status == AttemptStatus.PROCESSING && firstDispatchedAt == null) {
            "보내지 않은 집힌 시도만 되돌립니다: status=$status, attemptId=$id"
        }
        moveTo(AttemptStatus.PENDING)
        leaseUntil = null
    }

    fun requestNetCancel(at: Instant) {
        check(status == AttemptStatus.PROCESSING && firstDispatchedAt != null) {
            "집어 둔 보낸 시도만 망취소합니다: status=$status, attemptId=$id"
        }
        netCancelRequestedAt = netCancelRequestedAt ?: at
    }

    fun recordResend(at: Instant) {
        check(status == AttemptStatus.PROCESSING && firstDispatchedAt != null && resentAt == null) {
            "집어 둔 보낸 시도만 한 번 다시 보냅니다: status=$status, attemptId=$id"
        }
        resentAt = at
    }

    fun succeed(paymentKey: String, approvedAt: Instant, at: Instant, receiptUrl: String? = null) {
        moveTo(AttemptStatus.SUCCEEDED)
        this.paymentKey = paymentKey
        this.approvedAt = approvedAt
        recordReceiptUrl(receiptUrl)
        completedAt = at
        errorCode = null
        release()
    }

    fun recordReceiptUrl(url: String?): Boolean {
        if (receiptUrl != null || url == null) return false
        receiptUrl = url
        return true
    }

    fun recordApprovalAfterDecline(paymentKey: String, approvedAt: Instant) {
        check(status == AttemptStatus.FAILED && (this.paymentKey == null || this.paymentKey == paymentKey)) {
            "거절로 닫힌 시도에만 한 승인 사실을 덧붙입니다: status=$status, attemptId=$id"
        }
        this.paymentKey = paymentKey
        this.approvedAt = approvedAt
    }

    fun fail(errorCode: String, at: Instant) {
        moveTo(AttemptStatus.FAILED)
        this.errorCode = errorCode
        completedAt = at
        release()
    }

    fun markUnknown(nextCheckAt: Instant?, errorCode: String?) {
        moveTo(AttemptStatus.UNKNOWN)
        this.errorCode = errorCode
        nextAttemptAt = nextCheckAt
        leaseUntil = null
    }

    fun flagManualReview(code: String? = null) {
        requiresManualReview = true
        if (code != null) errorCode = code
    }

    fun clearManualReview() {
        check(status == AttemptStatus.PROCESSING) { "확정 직전이 아닌 시도의 수동 확인은 내리지 않습니다: status=$status, attemptId=$id" }
        requiresManualReview = false
    }

    fun confirmByOperator() {
        check(status == AttemptStatus.SUCCEEDED || status == AttemptStatus.FAILED) {
            "확정되지 않은 시도의 수동 확인은 운영자가 끝낼 수 없습니다: status=$status, attemptId=$id"
        }
        requiresManualReview = false
    }

    fun requireCompensation() {
        check(status == AttemptStatus.SUCCEEDED) { "승인되지 않은 시도는 보상 대상이 아닙니다: status=$status, attemptId=$id" }
        errorCode = COMPENSATION_REQUIRED
    }

    private fun release() {
        nextAttemptAt = null
        leaseUntil = null
    }

    private fun moveTo(next: AttemptStatus) {
        check(status.canTransitionTo(next)) { "승인 시도 상태 전이가 허용되지 않습니다: $status -> $next, attemptId=$id" }
        status = next
    }

    companion object {
        const val MAX_ORDER_ID_LENGTH = 64

        const val COMPENSATION_REQUIRED = "COMPENSATION_REQUIRED"

        fun prepare(
            cycle: Cycle,
            method: PaymentMethod,
            attemptNumber: Int,
            orderId: String,
            orderName: String,
            chargeGeneration: Long,
            runAt: Instant,
        ): PaymentAttempt {
            require(cycle.contractId == method.contractId && cycle.subscriptionId == method.subscriptionId) {
                "cycle 과 수단의 root·계약이 다릅니다"
            }
            return PaymentAttempt(
                id = null,
                subscriptionId = cycle.subscriptionId,
                cycleId = requireNotNull(cycle.id) { "저장되지 않은 cycle 입니다" },
                contractId = cycle.contractId,
                scope = method.scope,
                paymentMethodId = requireNotNull(method.id) { "저장되지 않은 수단입니다" },
                methodVersion = method.methodVersion,
                attemptNumber = attemptNumber,
                orderId = orderId,
                amountKrw = cycle.amountKrw,
                currency = cycle.planSnapshot.currency,
                orderName = orderName,
                chargeGenerationSnapshot = chargeGeneration,
                status = AttemptStatus.PENDING,
                paymentKey = null,
                approvedAt = null,
                claimGeneration = 0,
                firstDispatchedAt = null,
                completedAt = null,
                nextAttemptAt = runAt,
                leaseUntil = null,
                requiresManualReview = false,
                errorCode = null,
                createdAt = null,
                receiptUrl = null,
                netCancelRequestedAt = null,
                resentAt = null,
            )
        }

        fun restore(
            id: String,
            subscriptionId: String,
            cycleId: String,
            contractId: String,
            scope: ProviderScope,
            paymentMethodId: String,
            methodVersion: Long,
            attemptNumber: Int,
            orderId: String,
            amountKrw: Long,
            currency: String,
            orderName: String,
            chargeGenerationSnapshot: Long,
            status: AttemptStatus,
            paymentKey: String?,
            approvedAt: Instant?,
            claimGeneration: Long,
            firstDispatchedAt: Instant?,
            completedAt: Instant?,
            nextAttemptAt: Instant?,
            leaseUntil: Instant?,
            requiresManualReview: Boolean,
            errorCode: String?,
            createdAt: Instant,
            receiptUrl: String?,
            netCancelRequestedAt: Instant?,
            resentAt: Instant?,
        ): PaymentAttempt = PaymentAttempt(
            id, subscriptionId, cycleId, contractId, scope, paymentMethodId, methodVersion,
            attemptNumber, orderId, amountKrw, currency, orderName, chargeGenerationSnapshot,
            status, paymentKey, approvedAt, claimGeneration, firstDispatchedAt, completedAt,
            nextAttemptAt, leaseUntil, requiresManualReview, errorCode, createdAt, receiptUrl,
            netCancelRequestedAt, resentAt,
        )
    }
}
