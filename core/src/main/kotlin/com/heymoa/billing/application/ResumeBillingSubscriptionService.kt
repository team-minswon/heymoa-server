package com.heymoa.billing.application

import com.heymoa.billing.application.CancelBillingSubscriptionService.Companion.stateOf
import com.heymoa.billing.application.dto.BillingSubscriptionState
import com.heymoa.billing.application.dto.ChangeBillingSubscriptionCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class ResumeBillingSubscriptionService(
    private val commandHandler: BillingCommandHandler,
    private val subscriptions: SubscriptionRepository,
    private val methods: PaymentMethodRepository,
    private val attempts: PaymentAttemptRepository,
    private val access: WorkspaceAccessHandler,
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
        if (root.version != command.expectedVersion || root.status != SubscriptionStatus.ACTIVE ||
            root.renewalDueAt(now) || !root.acceptNewGrants
        ) {
            throw BillingStateChangedException()
        }
        val method = methods.findActiveBySubscriptionId(subscriptionId) ?: throw BillingStateChangedException()
        if (!access.isAdmin(command.workspaceId, method.payerUserId)) throw BillingStateChangedException()
        if (attempts.existsUnsettledBySubscriptionId(subscriptionId)) throw BillingInProgressException()
        if (root.cancelAtPeriodEnd) {
            subscriptions.save(root.apply { resume() })
            log.info(
                "결제 구독 해지 예약 취소 완료: workspaceId={}, userId={}, subscriptionId={}",
                command.workspaceId,
                command.userId,
                subscriptionId,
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
        private val OPERATION = BillingOperation.RESUME_SUBSCRIPTION
    }
}
