package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleKind
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.SecretText
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 집힌(claim) 승인 시도 하나를 실행하거나 복구한다. **TX 밖에서 부른다.** 「전송 기록 TX → PG 호출 → 결과 TX」로 나눈다.
 *
 * **승인 요청은 시도마다 한 번만 보낸다**(D04 1번). PG 에 멱등키가 없어 같은 주문번호를 다시 보내도 두 번 청구되지 않는다는 보장이 없다.
 * 그래서 전송 기록이 있는 시도의 복구는 원 주문을 **조회만** 하고 그 결과(승인·거절·못 찾음·불명)를 그대로 결과 TX 에 넘긴다. 못 찾음·불명은
 * UNKNOWN 으로 남아 다음 복구가 다시 조회하고, 복구 한도를 넘으면 수동 확인이 선다([ApplyChargeResultHandler]). 새 시도·새 주문번호로 우회하지
 * 않는다.
 *
 * 어댑터가 「보내지 못했음」([ChargeNotSent], 승인 요청이 PG 에 닿지 않은 것이 확실함)을 돌려주면 전송 기록을 지우고 PENDING 으로 되돌린다
 * (D04 2번). 다음 실행 tick 이 같은 시도를 다시 보낸다. 따로 한도를 두지 않는다 — 처음 예정 시각을 그대로 두므로 오래 못 보내면 결제 이상
 * 감시([WatchBillingHandler])가 밀린 일로 센다.
 *
 * 보낼지는 **보내기 직전에** 전송 기록 TX 안에서 잠근 행으로 다시 본다. 조회·앞선 항목의 HTTP·잠금 대기만큼 tick 시작 시각은 낡았다.
 * 아직 한 번도 안 보낸 시도는 그 사이 청구가 중단됐으면(청구 세대가 바뀌었거나 새 권한 금지) 보내지 않고 `CHARGE_HALTED` 로 닫는다.
 * 그 사이 카드가 바뀌었으면(교체로 옛 수단 RETIRED) 같은 계약의 지금 ACTIVE 수단으로 다시 묶어 보내고, 묶을 수단이 없으면 보내지 않고
 * 확정 거절(`NO_ACTIVE_METHOD`)로 닫는다. **한 번이라도 PG 에 닿았을 수 있는 시도는 원래 수단·주문번호로만 복구한다.**
 *
 * 보낼 준비(빌링키 암호문 확인·복호화·포트 해석)는 같은 전송 기록 TX 안에서 `recordDispatch` 앞에 한다. 준비가 실패하면 PG 에 닿지 않았으니
 * TX 가 되돌려져 전송 기록이 남지 않고, 리스가 지나면 복구 tick 이 조회가 아니라 전송을 다시 시도한다.
 *
 * **첫 구매만 망취소로 닫는다**(APP-1600). 조회가 「없다」고 답했고 첫 전송 뒤 [BillingProperties.netCancelAfter] 이상
 * [BillingProperties.netCancelWindow] 미만이면 같은 복구 회차·같은 claim 에서 망취소를 부른다. 「없음」이면 확정 거절(`NET_CANCEL_NOT_FOUND`)로
 * 닫고, 「취소함·이미 취소」면 그 답으로 닫지 않고 곧바로 다시 조회해 취소된 승인으로 반영한다(보상 환불 길, [ApplyChargeResultHandler]).
 * 그 밖이면 UNKNOWN 으로 두고 다음 회차가 조회부터 다시 한다. 갱신은 망취소하지 않는다 — 성공한 망취소가 정상 결제를 취소하면 구독이 끝난다.
 *
 * 승인이 결과 불명이면 다음 승인 전송을 잠시 쉰다([ChargeSendPause]). 쉬는 동안 집힌 시도는 같은 전송 기록 TX 에서 보내지 않고 PENDING 으로
 * 되돌린다. 확정 결과(승인·거절)가 오면 풀리고, 「보내지 못했음」과 조회 결과는 건드리지 않는다.
 */
@Component
class ChargeAttemptHandler(
    private val attempts: PaymentAttemptRepository,
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val methods: PaymentMethodRepository,
    private val registry: BillingProviderRegistry,
    private val secrets: BillingSecretPort,
    private val results: ApplyChargeResultHandler,
    private val pause: ChargeSendPause,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 보내거나 닫았으면 true, 전송 보류로 보내지 않고 PENDING 으로 되돌렸으면 false. */
    fun charge(claimed: PaymentAttempt, clock: Clock): Boolean {
        val attemptId = requireNotNull(claimed.id)
        var noMethod = false
        var deferred = false
        val dispatched = transactionTemplate.execute {
            // 결과 TX 와 같은 줄(root → attempt)로 잠가 청구 중단과 선형화한다
            val root = requireNotNull(subscriptions.findByIdForUpdate(claimed.subscriptionId))
            val attempt = lockClaimed(claimed) ?: return@execute null // 다른 작업자가 다시 집었다
            val now = clock.instant()
            if (pause.isPaused(now)) {
                // 앞선 승인이 결과 불명이라 쉬는 중이다. 보내지 않았으니 PG 효과가 없고, 예정 시각 그대로 보류가 풀린 뒤 다시 집힌다
                attempts.save(attempt.apply { deferUndispatched() })
                deferred = true
                return@execute null
            }
            if (root.haltedSince(attempt.chargeGenerationSnapshot)) {
                // 한 번도 안 보냈으니 PG 효과가 없다. 슬롯을 비워도 안전하고, 보냈다면 보상 환불할 돈을 처음부터 만들지 않는다
                attempts.save(attempt.apply { fail(CHARGE_HALTED, now) })
                log.info("결제 승인 전송 중단 완료: attemptId={}, reason={}", attemptId, CHARGE_HALTED)
                return@execute null
            }
            if (attempts.findAllByCycleId(attempt.cycleId).any { it.id != attempt.id && it.requiresManualReview }) {
                // 같은 회차의 다른 시도가 모순(늦은 승인 등)으로 격리됐다. 사람이 볼 때까지 이 회차로 돈을 더 받지 않는다. 한 번도 안 보냈으니 PG 효과가 없다
                attempts.save(attempt.apply { fail(CYCLE_UNDER_REVIEW, now) })
                log.info("결제 승인 전송 중단 완료: attemptId={}, reason={}", attemptId, CYCLE_UNDER_REVIEW)
                return@execute null
            }
            if (root.pastDueExpiredAt(now)) {
                // 미납 유예가 끝난 뒤에 깨어난 시도(자동 재시도·새 카드 청구)는 보내지 않는다. 한 번도 안 보냈으니 PG 효과가 없고, 다음 갱신 tick 이 닫는다
                attempts.save(attempt.apply { fail(PAST_DUE_EXPIRED, now) })
                log.info("결제 승인 전송 중단 완료: attemptId={}, reason={}", attemptId, PAST_DUE_EXPIRED)
                return@execute null
            }
            // 한 번도 안 보냈으니 PG 효과가 없다. 그 사이 카드가 바뀌었으면 지금 ACTIVE 수단(결제자)으로 다시 묶는다
            val active = methods.findActiveBySubscriptionId(attempt.subscriptionId)
                ?.takeIf { it.contractId == attempt.contractId }
            if (active == null) {
                noMethod = true
                return@execute null
            }
            val bound = if (active.id ==
                attempt.paymentMethodId
            ) {
                attempt
            } else {
                attempts.rebindUndispatched(attempt, active)
            }
            // 보낼 준비(암호문·복호화·포트)가 실패하면 예외로 이 TX 가 되돌려져 전송 기록이 남지 않는다. 리스가 지나면 복구가 다시 보낸다
            val ciphertext = checkNotNull(active.billingKeyCiphertext) { "폐기된 수단으로 청구할 수 없습니다: methodId=${active.id}" }
            val billingKey = secrets.decrypt(ciphertext)
            val port = registry.portFor(bound.scope)
            bound.recordDispatch(now)
            Dispatch(attempts.save(bound), billingKey, port)
        }
        if (noMethod) {
            // 묶을 수단이 없다. 보내지 않고 확정 거절과 같게 닫는다(갱신이면 그 자리에서 ENDED/UNPAID)
            results.apply(attemptId, claimed.claimGeneration, ChargeDeclined(NO_ACTIVE_METHOD), clock.instant())
            log.info("결제 승인 전송 중단 완료: attemptId={}, reason={}", attemptId, NO_ACTIVE_METHOD)
            return true
        }
        val (sent, billingKey, port) = dispatched ?: return !deferred
        val result = port.charge(
            ChargeRequest(
                scope = sent.scope,
                billingKey = billingKey,
                orderId = sent.orderId,
                orderName = sent.orderName,
                amountKrw = sent.amountKrw,
            ),
        )
        val lookup: ChargeLookupResult = when (result) {
            is ChargeApproved -> result.also { pause.recordSettled() }

            is ChargeDeclined -> result.also { pause.recordSettled() }

            is ChargeUnknown -> result.also { pause.recordUnknown(clock.instant()) }

            is ChargeNotSent -> {
                returnUndispatched(claimed, result, clock)
                return true
            }
        }
        results.apply(attemptId, claimed.claimGeneration, lookup, clock.instant())
        return true
    }

    /** 결과 TX 와 같은 줄(root → attempt)·같은 세대 확인으로 전송 기록을 지운다. 그 사이 다른 작업자가 집었으면 무효과다. */
    private fun returnUndispatched(claimed: PaymentAttempt, result: ChargeNotSent, clock: Clock) {
        transactionTemplate.executeWithoutResult {
            requireNotNull(subscriptions.findByIdForUpdate(claimed.subscriptionId))
            val attempt = lockClaimed(claimed) ?: return@executeWithoutResult
            attempts.save(attempt.apply { returnUndispatched(clock.instant()) })
            log.warn("결제 승인 미전송 되돌림 완료: attemptId={}, reason={}", attempt.id, result.reason)
        }
    }

    /** [charge] 와 같다 — 전송 보류로 되돌렸을 때만 false. 조회 결과는 보류와 무관하다. */
    fun recover(claimed: PaymentAttempt, clock: Clock): Boolean {
        // 집고 나서 전송 기록 전에 죽었거나 「보내지 못했음」으로 되돌아온 뒤 리스가 지났다. 아직 PG 에 닿지 않았으니 첫 전송이다
        val dispatchedAt = claimed.firstDispatchedAt ?: return charge(claimed, clock)
        val port = registry.portFor(claimed.scope)
        val lookup = FindChargeRequest(claimed.scope, claimed.orderId, dispatchedAt)
        val found = port.findCharge(lookup)
        val result = if (found == ChargeLookupResult.NotFound &&
            netCancelable(claimed, dispatchedAt, clock.instant())
        ) {
            netCancel(claimed, port, lookup) ?: found
        } else {
            found
        }
        results.apply(requireNotNull(claimed.id), claimed.claimGeneration, result, clock.instant())
        return true
    }

    /** 첫 구매이고 망취소 시각 안이다. 회차 종류는 바뀌지 않아 잠그지 않고 읽는다. */
    private fun netCancelable(claimed: PaymentAttempt, dispatchedAt: Instant, now: Instant): Boolean {
        val elapsed = Duration.between(dispatchedAt, now)
        return elapsed >= properties.netCancelAfter && elapsed < properties.netCancelWindow &&
            cycles.findById(claimed.cycleId)?.kind == CycleKind.PURCHASE
    }

    /** 망취소로 얻은 확정 사실. null 이면 아직 모른다(UNKNOWN 으로 두고 다음 회차에 조회부터 다시). */
    private fun netCancel(
        claimed: PaymentAttempt,
        port: BillingProviderPort,
        lookup: FindChargeRequest,
    ): ChargeLookupResult? {
        val answer = port.netCancel(NetCancelRequest(claimed.scope, claimed.orderId))
        log.info(
            "결제 망취소 응답 완료: attemptId={}, orderId={}, result={}",
            claimed.id,
            claimed.orderId,
            answer.javaClass.simpleName,
        )
        return when (answer) {
            NetCancelResult.NotFound -> ChargeDeclined(NET_CANCEL_NOT_FOUND)

            NetCancelResult.Canceled, NetCancelResult.AlreadyCanceled -> {
                // 조회가 놓친 승인이 있었다. 망취소 답으로 닫지 않고 취소된 승인이 조회에 보일 때 그것으로 닫는다
                log.warn(
                    "결제 망취소 승인 발견: attemptId={}, orderId={}, result={}",
                    claimed.id,
                    claimed.orderId,
                    answer.javaClass.simpleName,
                )
                port.findCharge(lookup).takeIf { it is ChargeApproved && it.canceled }
            }

            is NetCancelResult.Unknown -> null
        }
    }

    /** 전송 기록 TX 가 넘기는 것. 평문 빌링키는 메모리에만 둔다. */
    private data class Dispatch(val attempt: PaymentAttempt, val billingKey: SecretText, val port: BillingProviderPort)

    private fun lockClaimed(claimed: PaymentAttempt): PaymentAttempt? =
        attempts.findByIdForUpdate(requireNotNull(claimed.id))
            ?.takeIf { it.claimGeneration == claimed.claimGeneration && it.status == AttemptStatus.PROCESSING }

    companion object {
        /** 보내기 전에 청구가 중단돼(담당자 이탈·강등·공간 삭제) 보내지 않고 닫은 시도의 정제 코드. */
        const val CHARGE_HALTED = "CHARGE_HALTED"

        /** 보내기 전에 묶을 ACTIVE 수단이 없어 보내지 않고 확정 거절로 닫은 시도의 정제 코드. */
        const val NO_ACTIVE_METHOD = "NO_ACTIVE_METHOD"

        /** 미납 유예가 끝난 뒤라 보내지 않고 닫은 시도(APP-1629). */
        const val PAST_DUE_EXPIRED = "PAST_DUE_EXPIRED"

        /** 같은 회차의 다른 시도가 수동 확인으로 격리돼 보내지 않았다. */
        const val CYCLE_UNDER_REVIEW = "CYCLE_UNDER_REVIEW"

        /** 첫 구매의 망취소가 「지금 승인된 것이 없다」고 답해 확정 거절로 닫은 시도의 정제 코드. */
        const val NET_CANCEL_NOT_FOUND = "NET_CANCEL_NOT_FOUND"
    }
}
