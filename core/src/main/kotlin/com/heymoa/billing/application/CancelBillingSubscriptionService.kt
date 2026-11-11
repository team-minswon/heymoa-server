package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingSubscriptionState
import com.heymoa.billing.application.dto.ChangeBillingSubscriptionCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 해지 예약. ADMIN 누구나 한다. **PG 를 부르지 않는다** — `cancel_at_period_end` 만 세우고, 기간 끝에 갱신 tick 이 청구 없이 ENDED 로 닫는다.
 * 기간 안의 ACTIVE 만 받고 금액이 정해지지 않은 거래가 있으면 409 `BILLING_IN_PROGRESS` 다.
 *
 * 낡은 명령이 새 상태를 덮지 않게 둘로 막는다(C01): 같은 requestKey 재전송은 다시 적용하지 않고 지금 상태를 돌려주며, 새 키라도
 * 화면이 본 root version 이 지금과 다르면 409 `BILLING_STATE_CHANGED` 다. 이미 예약돼 있으면 바꾸지 않는다.
 */
@Service
class CancelBillingSubscriptionService(
    private val commandHandler: BillingCommandHandler,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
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
        // 기간이 이미 끝났으면(갱신 대기) 해지 예약이 아니라 갱신 결과가 정한다
        if (root.version != command.expectedVersion || root.status != SubscriptionStatus.ACTIVE ||
            root.renewalDueAt(now)
        ) {
            throw BillingStateChangedException()
        }
        // 수동 확인은 막지 않는다 — 해지 예약은 PG 를 부르지 않고 다음 청구만 멈춘다. 진행 중·결과 불명만 막는다
        if (attempts.existsUnsettledBySubscriptionId(subscriptionId, includeManualReview = false)) {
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
