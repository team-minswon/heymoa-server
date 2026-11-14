package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingSubscriptionState
import com.heymoa.billing.application.dto.ChangeBillingSubscriptionCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * 해지 예약. ADMIN 누구나 한다. **PG 를 부르지 않는다** — `cancel_at_period_end` 만 세우고, 기간 끝에 갱신 tick 이 청구 없이 ENDED 로 닫는다.
 * 기간 안의 ACTIVE 와 **갱신 결과를 기다리는 ACTIVE**(기간이 끝나 갱신 회차가 열려 있다)를 받는다. 대기 중이면 뜻은 「지금 확인 중인 결제의
 * 다음부터 청구하지 않는다」다 — 열린 갱신 시도는 그대로 가고, 승인으로 확정되면 그 기간이 지급된 뒤 기간 끝에 청구 없이 EXPIRED, 거절로
 * 확정되면 미납 유예(PAST_DUE)이고 플래그는 남는다(`ApplyChargeResultHandler`·`RenewSubscriptionHandler` 는 이 플래그를 바꾸지 않는다). 기간이 끝났는데 갱신
 * 회차가 아직 없으면(갱신 tick 전) 409 `BILLING_STATE_CHANGED`, 기간 안인데 금액이 정해지지 않은 거래가 있으면 409 `BILLING_IN_PROGRESS` 다.
 *
 * 미납 유예(PAST_DUE, APP-1623) 중의 해지는 예약이 아니라 그 자리 종료다 — 열린 갱신 cycle ABANDONED·결과 대기 지급 회수·ENDED/EXPIRED.
 * 열린 갱신에 결과를 모르는 시도·수동 확인이 있으면 409 `BILLING_IN_PROGRESS` 다(유예 끝 종료와 같은 규칙).
 *
 * 낡은 명령이 새 상태를 덮지 않게 둘로 막는다(C01): 같은 requestKey 재전송은 다시 적용하지 않고 지금 상태를 돌려주며, 새 키라도
 * 화면이 본 root version 이 지금과 다르면 409 `BILLING_STATE_CHANGED` 다. 이미 예약돼 있으면 바꾸지 않는다.
 */
@Service
class CancelBillingSubscriptionService(
    private val commandHandler: BillingCommandHandler,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val cycles: CycleRepository,
    private val renewals: RenewSubscriptionHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: ChangeBillingSubscriptionCommand): BillingSubscriptionState {
        commandHandler.lockAsAdmin(command.workspaceId, command.userId)
        val root = commandHandler.lockRoot(command.workspaceId) ?: throw BillingStateChangedException()
        val subscriptionId = requireNotNull(root.id)
        val fingerprint = BillingCommandHandler.fingerprint(command.expectedVersion)
        if (commandHandler.replay(command.userId, subscriptionId, OPERATION, command.requestKey, fingerprint) != null) {
            return stateOf(root)
        }
        val now = clock.instant()
        if (root.status == SubscriptionStatus.PAST_DUE && root.version == command.expectedVersion) {
            endPastDue(command, root, fingerprint, now)
            return stateOf(root)
        }
        // root 를 잠근 뒤라 갱신 회차는 결과 TX 와 경합하지 않는다(잠금 순서 root → cycle, 읽기만 한다)
        val awaitingRenewal = awaitingRenewal(root, now)
        if (root.version != command.expectedVersion || root.status != SubscriptionStatus.ACTIVE ||
            (root.renewalDueAt(now) && !awaitingRenewal)
        ) {
            throw BillingStateChangedException()
        }
        // 수동 확인은 막지 않는다 — 해지 예약은 PG 를 부르지 않고 다음 청구만 멈춘다. 기간 안의 진행 중·결과 불명만 막는다
        if (!awaitingRenewal &&
            attempts.existsUnsettledBySubscriptionId(subscriptionId, includeManualReview = false)
        ) {
            throw BillingInProgressException()
        }
        if (!root.cancelAtPeriodEnd) {
            subscriptions.save(root.apply { scheduleCancel() })
            log.info(
                "결제 구독 해지 예약 완료: workspaceId={}, userId={}, subscriptionId={}, periodEnd={}",
                command.workspaceId,
                command.userId,
                subscriptionId,
                root.currentPeriod?.end,
            )
        }
        commandHandler.record(
            command.userId,
            subscriptionId,
            OPERATION,
            command.requestKey,
            fingerprint,
            subscriptionId,
        )
        return stateOf(root)
    }

    private fun endPastDue(
        command: ChangeBillingSubscriptionCommand,
        root: Subscription,
        fingerprint: ByteArray,
        now: Instant,
    ) {
        val subscriptionId = requireNotNull(root.id)
        // 잠금 순서 root → cycle. 결과가 정해지지 않은 재청구가 있으면 그 결과를 기다린다(늦은 승인이 닫힌 cycle 로 보상 환불되지 않게)
        if (cycles.findOpenBySubscriptionIdForUpdate(subscriptionId)?.let(renewals::hasUnsettled) == true) {
            throw BillingInProgressException()
        }
        renewals.endPastDue(root, SubscriptionClosedReason.EXPIRED, now)
        commandHandler.record(
            command.userId,
            subscriptionId,
            OPERATION,
            command.requestKey,
            fingerprint,
            subscriptionId,
        )
    }

    private fun awaitingRenewal(root: Subscription, now: Instant): Boolean =
        root.awaitingRenewal(now, cycles.findOpenBySubscriptionId(requireNotNull(root.id)))

    companion object {
        private val OPERATION = BillingOperation.CANCEL_SUBSCRIPTION

        fun stateOf(root: Subscription) = BillingSubscriptionState(
            requireNotNull(root.id),
            root.status,
            root.cancelAtPeriodEnd,
            root.currentPeriod,
            root.version,
        )
    }
}
