package com.heymoa.billing.domain

import java.time.Instant

/**
 * 승인 시도 하나(`billing_payment_attempts`). cycle 당 효과 슬롯(PENDING·PROCESSING·UNKNOWN·SUCCEEDED) 하나다.
 *
 * 첫 전송 뒤 금액·orderId·수단 버전은 불변이라 모두 `val` 이다. 승인 요청은 시도마다 한 번만 나간다(D04 1번). 외부 호출은 「claim TX([claim]) → HTTP →
 * 결과 TX」로 나뉘고, 결과 TX 는 잠근 행의 [claimGeneration] 으로 늦게 돌아온 작업자를 가린다. 다만 PG 가 확정한 사실(승인·거절)은
 * 세대가 달라도 버리지 않는다 — 그 판단은 결과 Service 의 몫이고 여기는 전이표만 지킨다.
 */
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
) {
    var status: AttemptStatus = status
        private set
    var paymentKey: String? = paymentKey
        private set

    /** PG 가 알려 준 승인 시각. 취소·취소 조회가 이 시각으로 원 거래를 찾는다(PG 는 주문번호 + 원거래 결제일자로 찾는다). */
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

    /** 수동 확인 격리. 세워도 슬롯은 비우지 않는다(UNKNOWN 을 FAILED 로 바꾸지 않는다). */
    var requiresManualReview: Boolean = requiresManualReview
        private set
    var errorCode: String? = errorCode
        private set

    /** PG 의 매출전표 주소(APP-1600). 응답 DTO 로만 내보내고 로그에 싣지 않는다 — 조회 토큰이 주소에 들 수 있다. */
    var receiptUrl: String? = receiptUrl
        private set

    init {
        require(attemptNumber >= 1 && amountKrw > 0)
        require(orderId.length in 1..MAX_ORDER_ID_LENGTH) { "orderId 는 1..$MAX_ORDER_ID_LENGTH 자입니다" }
        require(status != AttemptStatus.SUCCEEDED || (paymentKey != null && approvedAt != null && completedAt != null))
        require(status != AttemptStatus.PROCESSING || leaseUntil != null)
    }

    /**
     * 작업자가 이 시도를 집는다. PENDING(실행)·UNKNOWN(조회 복구)은 PROCESSING 으로 가고, 리스가 지난 PROCESSING 은 그대로 다시 집는다.
     * 어느 행을 집을지(예정 시각·리스 만료)는 저장소의 `SKIP LOCKED` 조회가 정한다.
     */
    fun claim(leaseUntil: Instant) {
        if (status != AttemptStatus.PROCESSING) moveTo(AttemptStatus.PROCESSING)
        claimGeneration++
        this.leaseUntil = leaseUntil
    }

    /** 승인 요청을 보내기 직전에 부른다. 한 시도는 한 번만 보낸다 — 이미 보낸 시도는 조회로만 확정한다. */
    fun recordDispatch(at: Instant) {
        check(status == AttemptStatus.PROCESSING) { "집지 않은 시도를 보낼 수 없습니다: status=$status, attemptId=$id" }
        check(firstDispatchedAt == null) { "이미 보낸 승인 시도는 다시 보내지 않습니다: attemptId=$id" }
        firstDispatchedAt = at
    }

    /**
     * 승인 요청이 PG 에 닿지 않은 것이 확실하다(어댑터의 「보내지 못했음」). 전송 기록을 지우고 PENDING 으로 되돌려 다음 실행 tick 이 같은
     * 시도·같은 주문번호로 다시 보낸다. 예정 시각은 처음 것을 그대로 둔다 — 오래 못 보내면 결제 이상 감시가 밀린 일로 센다.
     */
    fun returnUndispatched(at: Instant) {
        check(firstDispatchedAt != null) { "보내지 않은 시도는 되돌릴 전송 기록이 없습니다: attemptId=$id" }
        moveTo(AttemptStatus.PENDING)
        firstDispatchedAt = null
        nextAttemptAt = nextAttemptAt ?: at
        leaseUntil = null
    }

    /**
     * 집었지만 보내지 않고 PENDING 으로 되돌린다(승인 전송 보류 중). 전송 기록이 없는 시도만이다 — PG 효과가 없다. 예정 시각은 그대로 두어
     * 보류가 풀린 뒤 실행 tick 이 다시 집고, 리스는 비운다.
     */
    fun deferUndispatched() {
        check(status == AttemptStatus.PROCESSING && firstDispatchedAt == null) {
            "보내지 않은 집힌 시도만 되돌립니다: status=$status, attemptId=$id"
        }
        moveTo(AttemptStatus.PENDING)
        leaseUntil = null
    }

    fun succeed(paymentKey: String, approvedAt: Instant, at: Instant, receiptUrl: String? = null) {
        moveTo(AttemptStatus.SUCCEEDED)
        this.paymentKey = paymentKey
        this.approvedAt = approvedAt
        recordReceiptUrl(receiptUrl)
        completedAt = at
        // 결과 불명 때 남긴 코드를 지운다 — errorCode 는 확정 거절·격리의 까닭이다
        errorCode = null
        release()
    }

    /** 비어 있을 때만 채운다 — 승인 응답이든 뒤의 조회든 처음 받은 주소를 남긴다. 바뀌었으면 true. */
    fun recordReceiptUrl(url: String?): Boolean {
        if (receiptUrl != null || url == null) return false
        receiptUrl = url
        return true
    }

    fun fail(errorCode: String, at: Instant) {
        moveTo(AttemptStatus.FAILED)
        this.errorCode = errorCode
        completedAt = at
        release()
    }

    /** 결과를 모른다. [nextCheckAt] 에 복구 tick 이 조회로 다시 집는다. */
    fun markUnknown(nextCheckAt: Instant, errorCode: String?) {
        moveTo(AttemptStatus.UNKNOWN)
        this.errorCode = errorCode
        nextAttemptAt = nextCheckAt
        leaseUntil = null
    }

    /** [code] 가 있으면 격리 까닭으로 남긴다(금액 모순·결과 모순). */
    fun flagManualReview(code: String? = null) {
        requiresManualReview = true
        if (code != null) errorCode = code
    }

    /**
     * 결과 불명이 오래 가 세운 수동 확인을 내린다. PG 가 확정한 사실을 반영하기 직전([AttemptStatus.PROCESSING])에만 부른다 — 확정된 시도가
     * 사람이 풀 때까지 새 청구를 막지 않게. 모순 격리인지는 부르는 쪽이 가린다.
     */
    fun clearManualReview() {
        check(status == AttemptStatus.PROCESSING) { "확정 직전이 아닌 시도의 수동 확인은 내리지 않습니다: status=$status, attemptId=$id" }
        requiresManualReview = false
    }

    /** 운영자가 PG 화면에서 확인한 결과와 이 확정 상태가 같아 수동 확인을 끝낸다(APP-1576). 확정된 시도에만 부른다. */
    fun confirmByOperator() {
        check(status == AttemptStatus.SUCCEEDED || status == AttemptStatus.FAILED) {
            "확정되지 않은 시도의 수동 확인은 운영자가 끝낼 수 없습니다: status=$status, attemptId=$id"
        }
        requiresManualReview = false
    }

    /**
     * 승인은 확정됐지만 권한으로 바꾸지 못한다(청구 중단이 먼저 커밋됐다). 승인 사실은 그대로 두고 까닭만 남긴다 — 돈은 같은 결과 TX 가 만든
     * 보상 환불(COMPENSATION)이 돌려주므로 수동 확인을 세우지 않는다.
     */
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
        /** DB `order_id VARCHAR(64)` 와 같다. PG 별 하한은 어댑터가 따로 본다. */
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
        ): PaymentAttempt = PaymentAttempt(
            id, subscriptionId, cycleId, contractId, scope, paymentMethodId, methodVersion,
            attemptNumber, orderId, amountKrw, currency, orderName, chargeGenerationSnapshot,
            status, paymentKey, approvedAt, claimGeneration, firstDispatchedAt, completedAt,
            nextAttemptAt, leaseUntil, requiresManualReview, errorCode, createdAt, receiptUrl,
        )
    }
}
