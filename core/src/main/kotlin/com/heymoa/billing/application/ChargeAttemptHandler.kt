package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * 집힌(claim) 승인 시도 하나를 실행하거나 복구한다. **TX 밖에서 부른다.** 「전송 기록 TX → PG 호출 → 결과 TX」로 나눈다.
 *
 * 복구는 먼저 원 주문을 **조회**한다. 승인·거절이면 그대로 반영하고, NotFound·불명이면 재전송 기한 안일 때만 **같은 orderId·같은 멱등키**로
 * 다시 보낸다. 기한 밖이거나 PG 가 재전송을 보장하지 않으면 조회만 반복한다. 새 시도·새 키로 우회하지 않는다.
 *
 * 보낼지는 **보내기 직전에** 전송 기록 TX 안에서 잠근 행·지금 시각([clock])으로 다시 본다. 조회·앞선 항목의 HTTP·잠금 대기만큼 tick 시작
 * 시각은 낡았다. 집행 대상이 아닌 공간에는 보내지 않는다(첫 전송·재전송 모두). 조회와 결과 반영은 집행과 무관하게 한다.
 * 아직 한 번도 안 보낸 시도는 그 사이 청구가 중단됐으면(청구 세대가 바뀌었거나 새 권한 금지) 보내지 않고 `CHARGE_HALTED` 로 닫는다.
 * 그 사이 카드가 바뀌었으면(교체로 옛 수단 RETIRED) 같은 계약의 지금 ACTIVE 수단으로 다시 묶어 보내고, 묶을 수단이 없으면 보내지 않고
 * 확정 거절(`NO_ACTIVE_METHOD`)로 닫는다. **한 번이라도 보낸 시도는 원래 수단·주문번호로만 복구한다.**
 */
@Component
class ChargeAttemptHandler(
    private val attempts: PaymentAttemptRepository,
    private val subscriptions: SubscriptionRepository,
    private val methods: PaymentMethodRepository,
    private val registry: BillingProviderRegistry,
    private val secrets: BillingSecretPort,
    private val results: ApplyChargeResultHandler,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun charge(claimed: PaymentAttempt, clock: Clock) {
        send(claimed, clock)
    }

    fun recover(claimed: PaymentAttempt, clock: Clock) {
        // 집고 나서 전송 기록 전에 죽었다. 아직 한 번도 안 보냈으니 첫 전송이다
        if (claimed.firstDispatchedAt == null) return charge(claimed, clock)
        val port = registry.portFor(claimed.scope)
        val found = port.findCharge(FindChargeRequest(claimed.scope, claimed.orderId, claimed.paymentKey))
        if (found is ChargeApproved || found is ChargeDeclined || !send(claimed, clock)) {
            results.apply(requireNotNull(claimed.id), claimed.claimGeneration, found, clock.instant())
        }
    }

    /** 보냈거나 다른 작업자가 다시 집었으면 true. 집행 범위·재전송 기한·정책이 막아 보내지 않았으면 false 다. */
    private fun send(claimed: PaymentAttempt, clock: Clock): Boolean {
        val attemptId = requireNotNull(claimed.id)
        val port = registry.portFor(claimed.scope)
        val policy = port.retryPolicy(claimed.scope)
        var blocked = false
        var noMethod = false
        val dispatched = transactionTemplate.execute {
            // 결과 TX 와 같은 줄(root → attempt)로 잠가 청구 중단과 선형화한다
            val root = requireNotNull(subscriptions.findByIdForUpdate(claimed.subscriptionId))
            val attempt = attempts.findByIdForUpdate(attemptId)
                ?.takeIf { it.claimGeneration == claimed.claimGeneration && it.status == AttemptStatus.PROCESSING }
                ?: return@execute null // 다른 작업자가 다시 집었다
            val now = clock.instant()
            if (attempt.firstDispatchedAt == null && root.haltedSince(attempt.chargeGenerationSnapshot)) {
                // 한 번도 안 보냈으니 PG 효과가 없다. 슬롯을 비워도 안전하고, 보냈다면 보상 환불할 돈을 처음부터 만들지 않는다
                attempts.save(attempt.apply { fail(CHARGE_HALTED, now) })
                log.info("결제 승인 전송 중단 완료: attemptId={}, reason={}", attemptId, CHARGE_HALTED)
                return@execute null
            }
            blocked = !properties.enforces(root.workspaceId) ||
                !policy.mayResend(attempt.firstDispatchedAt, attempt.mutationRetryDeadline, now)
            if (blocked) return@execute null
            val bound = if (attempt.firstDispatchedAt == null) {
                // 한 번도 안 보냈으니 PG 효과·멱등키가 없다. 그 사이 카드가 바뀌었으면 지금 ACTIVE 수단(결제자)으로 다시 묶는다
                val active = methods.findActiveBySubscriptionId(attempt.subscriptionId)
                    ?.takeIf { it.contractId == attempt.contractId }
                if (active == null) {
                    noMethod = true
                    return@execute null
                }
                if (active.id == attempt.paymentMethodId) attempt else attempts.rebindUndispatched(attempt, active)
            } else {
                attempt
            }
            bound.recordDispatch(now, policy.deadlineFor(now))
            attempts.save(bound)
        }
        if (noMethod) {
            // 묶을 수단이 없다. 보내지 않고 확정 거절과 같게 닫는다(갱신이면 미납 → 유예 끝에 UNPAID)
            results.apply(attemptId, claimed.claimGeneration, ChargeDeclined(NO_ACTIVE_METHOD), clock.instant())
            log.info("결제 승인 전송 중단 완료: attemptId={}, reason={}", attemptId, NO_ACTIVE_METHOD)
            return true
        }
        dispatched ?: return !blocked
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
        results.apply(attemptId, claimed.claimGeneration, lookup, clock.instant())
        return true
    }

    companion object {
        /** 보내기 전에 청구가 중단돼(담당자 이탈·강등·공간 삭제) 보내지 않고 닫은 시도의 정제 코드. */
        const val CHARGE_HALTED = "CHARGE_HALTED"

        /** 보내기 전에 묶을 ACTIVE 수단이 없어 보내지 않고 확정 거절로 닫은 시도의 정제 코드. */
        const val NO_ACTIVE_METHOD = "NO_ACTIVE_METHOD"
    }
}
