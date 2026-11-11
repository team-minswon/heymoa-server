package com.heymoa.billing.application

import com.heymoa.billing.application.CancelBillingSubscriptionService.Companion.RESULT_KIND
import com.heymoa.billing.application.CancelBillingSubscriptionService.Companion.stateOf
import com.heymoa.billing.application.dto.BillingSubscriptionState
import com.heymoa.billing.application.dto.ChangeBillingSubscriptionCommand
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 해지 예약을 기간 안에 푼다. **PG 를 부르지 않는다.** 다음 갱신이 결제자의 카드로 청구되므로 ACTIVE 수단의 결제자 본인만 한다 — 다른
 * ADMIN 이 남의 카드로 갱신을 되살리지 않는다(재결제와 같은 규칙). 결제자가 나갔거나 강등돼 청구가 멈춘 구독은 그 사람이 ADMIN 이 아니라
 * 여기 닿지 못하고, 공간 삭제(새 권한 금지)는 재개하지 않는다. 낡은 명령은 해지 예약과 같은 규칙(같은 키 재전송·root version)으로 거른다.
 */
@Service
class ResumeBillingSubscriptionService(
    private val commandHandler: BillingCommandHandler,
    private val subscriptions: SubscriptionRepository,
    private val methods: PaymentMethodRepository,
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
        if (method.payerUserId != command.userId) throw WorkspaceAccessDeniedException()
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
            RESULT_KIND,
            subscriptionId,
            now,
        )
        return stateOf(root)
    }

    companion object {
        private val OPERATION = BillingOperation.RESUME_SUBSCRIPTION
    }
}
