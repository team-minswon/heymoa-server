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
        val awaitingRenewal = awaitingRenewal(root, now)
        if (root.version != command.expectedVersion || root.status != SubscriptionStatus.ACTIVE ||
            (root.renewalDueAt(now) && !awaitingRenewal)
        ) {
            throw BillingStateChangedException()
        }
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
