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

/**
 * 해지 예약을 기간 안에 푼다. **PG 를 부르지 않는다.** ADMIN 누구나 한다(2026-11-11 결정) — 단 카드가 ACTIVE 이고 그 카드를 등록한 사람이
 * 아직 이 공간의 ADMIN 일 때만이다. 등록자가 나갔거나 강등되면 청구 중단이 카드를 REVOKED 로 내리므로 409 이고, 해지 예약과 같은 열을
 * 쓰는 청구 중단은 이 명령으로 풀리지 않는다. 공간 삭제(새 권한 금지)도 재개하지 않는다. 낡은 명령은 해지 예약과 같은 규칙(같은 키
 * 재전송·root version)으로 거른다.
 */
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
        // 다음 청구를 되살리므로 금전 결과가 정해지지 않았거나 수동 확인이 걸린 동안은 받지 않는다(해지 예약과 달리)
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
