package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingPaymentRetried
import com.heymoa.billing.application.dto.RetryBillingPaymentCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 확정 거절 뒤 같은 OPEN cycle 에 새 승인 시도(A2…)를 연다. 금액은 cycle 이 정하고 본문에서 받지 않는다. 화면이 본 실패 시도·root 버전·
 * 수단 버전이 지금과 다르면 409 `BILLING_STATE_CHANGED`, 결과 불명·처리 중·수동 확인·진행 중 등록이 있으면 409 `BILLING_IN_PROGRESS` 다.
 * 같은 requestKey·같은 본문은 같은 시도를 돌려준다. 새 시도는 새 orderId·새 멱등키이고, 실행은 tick 이 한다.
 *
 * 수단의 결제자 본인만 다시 결제한다 — 다른 ADMIN 이 남의 카드로 청구하지 않는다(그때는 카드 교체 등록).
 */
@Service
class RetryBillingPaymentService(
    private val commandHandler: BillingCommandHandler,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val methods: PaymentMethodRepository,
    private val setups: SetupRepository,
    private val registry: BillingProviderRegistry,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: RetryBillingPaymentCommand): BillingPaymentRetried {
        commandHandler.lockAsAdmin(command.workspaceId, command.userId)
        val root = commandHandler.lockRoot(command.workspaceId) ?: throw BillingStateChangedException()
        val subscriptionId = requireNotNull(root.id)
        val fingerprint = BillingCommandHandler.fingerprint(
            command.cycleId,
            command.expectedFailedAttemptId,
            command.expectedVersion,
            command.methodVersion,
        )
        commandHandler.replay(command.userId, subscriptionId, OPERATION, command.requestKey, fingerprint)?.let {
            return retriedOf(requireNotNull(attempts.findById(it)))
        }
        if (root.version != command.expectedVersion || !root.acceptNewGrants) throw BillingStateChangedException()
        val cycle = cycles.findByIdForUpdate(command.cycleId)
            ?.takeIf { it.subscriptionId == subscriptionId && it.status == CycleStatus.OPEN }
            ?: throw BillingStateChangedException()
        val tried = attempts.findAllByCycleId(command.cycleId)
        if (tried.any { it.status == AttemptStatus.SUCCEEDED }) throw BillingStateChangedException()
        if (tried.any { it.status.holdsEffectSlot } ||
            attempts.existsUnsettledBySubscriptionId(subscriptionId) ||
            setups.findInProgressBySubscriptionId(subscriptionId) != null
        ) {
            throw BillingInProgressException()
        }
        val failed = tried.lastOrNull()
        if (failed?.id != command.expectedFailedAttemptId || failed.status != AttemptStatus.FAILED) {
            throw BillingStateChangedException()
        }
        val method = methods.findActiveBySubscriptionId(subscriptionId)
            ?.takeIf { it.methodVersion == command.methodVersion && it.contractId == cycle.contractId }
            ?: throw BillingStateChangedException()
        if (method.payerUserId != command.userId) throw WorkspaceAccessDeniedException()

        val now = clock.instant()
        val attempt = attempts.save(
            PaymentAttempt.prepare(
                cycle = cycle,
                method = method,
                attemptNumber = failed.attemptNumber + 1,
                orderId = newOrderId(),
                idempotencyKey = newIdempotencyKey(),
                orderName = properties.plan.orderName,
                chargeGeneration = root.chargeGeneration,
                requestContractVersion = registry.portFor(method.scope).requestContractVersion,
                runAt = now,
            ),
        )
        val attemptId = requireNotNull(attempt.id)
        commandHandler.record(
            command.userId,
            subscriptionId,
            OPERATION,
            command.requestKey,
            fingerprint,
            RESULT_KIND,
            attemptId,
            now,
        )
        log.info(
            "결제 재시도 접수 완료: workspaceId={}, userId={}, cycleId={}, attemptId={}, attempt={}",
            command.workspaceId,
            command.userId,
            command.cycleId,
            attemptId,
            attempt.attemptNumber,
        )
        return retriedOf(attempt)
    }

    private fun retriedOf(attempt: PaymentAttempt) =
        BillingPaymentRetried(requireNotNull(attempt.id), attempt.cycleId, attempt.attemptNumber, attempt.status)

    companion object {
        private val OPERATION = BillingOperation.RETRY_ATTEMPT
        private const val RESULT_KIND = "ATTEMPT"
    }
}
