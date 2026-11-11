package com.heymoa.billing.domain

import java.time.Instant

/**
 * 환불 하나(`billing_refunds`). 원 승인([paymentAttemptId]) 한 건에 효과 슬롯(PENDING·PROCESSING·UNKNOWN·SUCCEEDED) 하나다 — origin 을
 * 합쳐서다. 원 승인의 root·계약·scope·금액을 고정하고 바꾸지 않는다. 외부 호출은 승인과 같은 「claim TX([claim]) → HTTP → 결과 TX」이고,
 * UNKNOWN 을 FAILED 로 바꾸는 경로는 없다(조회 복구 claim 으로만 확정한다).
 */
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
    /** USER 환불을 실행한 운영자가 적은 사유(문의 내용 요약). PG 로 보내지 않는다. 다른 출처는 null 이다. */
    val reasonNote: String?,
    status: RefundStatus,
    remoteTransactionKey: String?,
    claimGeneration: Long,
    firstDispatchedAt: Instant?,
    mutationRetryDeadline: Instant?,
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
    var mutationRetryDeadline: Instant? = mutationRetryDeadline
        private set
    var nextAttemptAt: Instant? = nextAttemptAt
        private set
    var leaseUntil: Instant? = leaseUntil
        private set
    var completedAt: Instant? = completedAt
        private set

    /** 자동으로 풀 수 없는 상태(거절·모순·조회 한도 초과). 세워도 슬롯은 비우지 않는다. */
    var requiresManualReview: Boolean = requiresManualReview
        private set
    var errorCode: String? = errorCode
        private set

    init {
        require(amountKrw > 0)
        require(status != RefundStatus.SUCCEEDED || (remoteTransactionKey != null && completedAt != null))
        require(status != RefundStatus.PROCESSING || leaseUntil != null)
        require(origin != RefundOrigin.COMPENSATION || (requestedByUserId == null && idempotencyKey != null))
        require(origin != RefundOrigin.USER || (requestedByUserId != null && idempotencyKey != null))
        require(reasonNote == null || reasonNote.length <= MAX_REASON_NOTE_LENGTH) { "환불 사유가 너무 깁니다" }
    }

    /** 작업자가 집는다. PENDING(실행)·UNKNOWN(조회 복구)은 PROCESSING 으로 가고, 리스가 지난 PROCESSING 은 그대로 다시 집는다. */
    fun claim(leaseUntil: Instant) {
        if (status != RefundStatus.PROCESSING) moveTo(RefundStatus.PROCESSING)
        claimGeneration++
        this.leaseUntil = leaseUntil
    }

    /** 첫 취소 요청을 보내기 직전에 부른다. 재전송이면 처음 시각·기한을 그대로 둔다. */
    fun recordDispatch(at: Instant, retryDeadline: Instant?) {
        check(status == RefundStatus.PROCESSING) { "집지 않은 환불을 보낼 수 없습니다: status=$status, refundId=$id" }
        if (firstDispatchedAt != null) return
        firstDispatchedAt = at
        mutationRetryDeadline = retryDeadline
    }

    fun succeed(transactionKey: String, at: Instant) {
        moveTo(RefundStatus.SUCCEEDED)
        remoteTransactionKey = transactionKey
        completedAt = at
        // 결과 불명 때 남긴 코드와 조회 한도가 세운 수동 확인을 지운다 — 확정된 환불이 사람이 풀 때까지 새 청구를 막지 않게.
        // 수동 확인을 세우는 다른 자리(거절·모순)는 확정된 환불에서만 일어난다
        errorCode = null
        requiresManualReview = false
        release()
    }

    /** PG 가 취소를 확정 거절했다. 돈이 돌아가지 않은 채라 사람이 본다. */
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

    /**
     * 운영자가 PG 화면에서 확인한 결과와 이 확정 상태가 같아 수동 확인을 끝낸다(APP-1576). 거절(FAILED)을 끝내면 효과 슬롯 밖이라 같은 승인에
     * 환불을 다시 걸 수 있다.
     */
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
        /**
         * 승인은 확정됐지만 권한을 줄 수 없어 돈을 돌려주는 시스템 전액 취소 의도. 원 승인의 결과 TX 에서 만든다. 원 attempt·계약·금액을
         * 고정하고 [runAt] 에 실행 tick 이 집는다.
         */
        fun compensation(attempt: PaymentAttempt, idempotencyKey: String, reasonCode: String, runAt: Instant): Refund {
            check(attempt.status == AttemptStatus.SUCCEEDED) { "승인되지 않은 시도는 환불할 수 없습니다: attemptId=${attempt.id}" }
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
                mutationRetryDeadline = null,
                nextAttemptAt = runAt,
                leaseUntil = null,
                completedAt = null,
                requiresManualReview = false,
                errorCode = null,
                createdAt = null,
            )
        }

        /**
         * 사용자 문의로 운영자가 실행하는 전액 환불(출처 값은 web 계약에 노출돼 USER 그대로다). [requestedByUserId] 는 실행한 운영자, [reasonNote] 는
         * 그 사유다. 원 승인의 root·계약·scope·금액을 고정하고 [runAt] 에 실행 tick 이 집는다.
         */
        fun user(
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
                origin = RefundOrigin.USER,
                idempotencyKey = idempotencyKey,
                reasonCode = USER_REQUESTED,
                requestedByUserId = requestedByUserId,
                reasonNote = reasonNote,
                status = RefundStatus.PENDING,
                remoteTransactionKey = null,
                claimGeneration = 0,
                firstDispatchedAt = null,
                mutationRetryDeadline = null,
                nextAttemptAt = runAt,
                leaseUntil = null,
                completedAt = null,
                requiresManualReview = false,
                errorCode = null,
                createdAt = null,
            )
        }

        /**
         * 우리 서버를 거치지 않은 전액 취소(PG 화면 취소 등)를 PG 단건 조회로 확인한 조정 기록(거래 대사, APP-1561). 취소 API 를 부르지 않으므로
         * 처음부터 원 취소 키가 있는 SUCCEEDED 다(`ck_billing_refunds_reconciliation`). 멱등키·요청자가 없다.
         */
        fun reconciliation(attempt: PaymentAttempt, transactionKey: String, canceledAt: Instant): Refund {
            check(attempt.status == AttemptStatus.SUCCEEDED) { "승인되지 않은 시도는 환불할 수 없습니다: attemptId=${attempt.id}" }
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
                mutationRetryDeadline = null,
                nextAttemptAt = null,
                leaseUntil = null,
                completedAt = canceledAt,
                requiresManualReview = false,
                errorCode = null,
                createdAt = null,
            )
        }

        const val USER_REQUESTED = "USER_REQUESTED"
        const val EXTERNAL_CANCEL = "EXTERNAL_CANCEL"

        /** DB `reason_note VARCHAR(500)` 과 같다. 요청 DTO 가 같은 상한으로 먼저 거른다. */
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
            mutationRetryDeadline: Instant?,
            nextAttemptAt: Instant?,
            leaseUntil: Instant?,
            completedAt: Instant?,
            requiresManualReview: Boolean,
            errorCode: String?,
            createdAt: Instant,
        ): Refund = Refund(
            id, subscriptionId, contractId, paymentAttemptId, scope, amountKrw, origin, idempotencyKey, reasonCode,
            requestedByUserId, reasonNote, status, remoteTransactionKey, claimGeneration, firstDispatchedAt,
            mutationRetryDeadline, nextAttemptAt, leaseUntil, completedAt, requiresManualReview, errorCode, createdAt,
        )
    }
}
