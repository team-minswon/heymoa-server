package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.PaymentAttempt
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * 집힌(claim) 승인 시도 하나를 실행하거나 복구한다. **TX 밖에서 부른다.** 「전송 기록 TX → PG 호출 → 결과 TX」로 나눈다.
 *
 * 복구는 먼저 원 주문을 **조회**한다. 승인·거절이면 그대로 반영하고, NotFound·불명이면 재전송 기한 안일 때만 **같은 orderId·같은 멱등키**로
 * 다시 보낸다. 기한 밖이거나 PG 가 재전송을 보장하지 않으면 조회만 반복한다. 새 시도·새 키로 우회하지 않는다.
 */
@Component
class ChargeAttemptHandler(
    private val attempts: PaymentAttemptRepository,
    private val methods: PaymentMethodRepository,
    private val registry: BillingProviderRegistry,
    private val secrets: BillingSecretPort,
    private val results: ApplyChargeResultHandler,
    private val transactionTemplate: TransactionTemplate,
) {
    fun charge(claimed: PaymentAttempt, now: Instant) = send(claimed, now)

    fun recover(claimed: PaymentAttempt, now: Instant) {
        // 집고 나서 전송 기록 전에 죽었다. 아직 한 번도 안 보냈으니 첫 전송이다
        if (claimed.firstDispatchedAt == null) return send(claimed, now)
        val port = registry.portFor(claimed.scope)
        val found = port.findCharge(FindChargeRequest(claimed.scope, claimed.orderId, claimed.paymentKey))
        val resend = found !is ChargeApproved && found !is ChargeDeclined &&
            port.retryPolicy(claimed.scope).mayResend(claimed.firstDispatchedAt, claimed.mutationRetryDeadline, now)
        if (resend) {
            send(
                claimed,
                now,
            )
        } else {
            results.apply(requireNotNull(claimed.id), claimed.claimGeneration, found, now)
        }
    }

    private fun send(claimed: PaymentAttempt, now: Instant) {
        val attemptId = requireNotNull(claimed.id)
        val port = registry.portFor(claimed.scope)
        val policy = port.retryPolicy(claimed.scope)
        val dispatched = transactionTemplate.execute {
            attempts.findByIdForUpdate(attemptId)
                ?.takeIf { it.claimGeneration == claimed.claimGeneration && it.status == AttemptStatus.PROCESSING }
                ?.let { attempt ->
                    attempt.recordDispatch(now, policy.deadlineFor(now))
                    attempts.save(attempt)
                }
        } ?: return // 다른 작업자가 다시 집었다
        val method = requireNotNull(methods.findById(dispatched.paymentMethodId))
        val billingKey = checkNotNull(method.billingKeyCiphertext) { "폐기된 수단으로 청구할 수 없습니다: methodId=${method.id}" }
        val result = port.charge(
            ChargeRequest(
                scope = dispatched.scope,
                billingKey = secrets.decrypt(billingKey),
                customerKey = dispatched.providerCustomerKey,
                orderId = dispatched.orderId,
                orderName = dispatched.orderName,
                amountKrw = dispatched.amountKrw,
                idempotencyKey = dispatched.idempotencyKey,
            ),
        )
        val lookup: ChargeLookupResult = when (result) {
            is ChargeApproved -> result
            is ChargeDeclined -> result
            is ChargeUnknown -> result
        }
        results.apply(attemptId, claimed.claimGeneration, lookup, now)
    }
}
