package com.heymoa.billing.application

import com.heymoa.billing.application.dto.DeleteBillingPaymentMethodCommand
import com.heymoa.billing.application.exception.BillingMethodInUseException
import com.heymoa.billing.application.exception.BillingPaymentMethodNotFoundException
import com.heymoa.billing.domain.MethodStatus
import com.heymoa.billing.domain.SubscriptionStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * ADMIN 이 등록된 카드를 지운다(APP-1559). 구독이 없거나(FREE·ENDED) 해지 예약 중일 때만 받는다 — 살아 있는 구독의 유일한 카드는 409
 * `BILLING_METHOD_IN_USE` 다(해지 예약이나 카드 교체를 먼저 한다). 이 명령은 삭제 **의도**만 남기고(수단 REVOKED), PG 삭제는 복구 tick 의
 * [BillingKeyDeletionHandler] 가 미정산 거래가 끝난 뒤 보낸다. 이미 지웠거나 지우는 중이면 그대로 끝낸다(멱등). 거래 기록은 지우지 않는다.
 * 이 공간의 수단이 아니거나 없으면 404 `BILLING_PAYMENT_METHOD_NOT_FOUND` 다.
 */
@Service
class DeleteBillingPaymentMethodService(
    private val commandHandler: BillingCommandHandler,
    private val methods: PaymentMethodRepository,
    private val keyDeletion: BillingKeyDeletionHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: DeleteBillingPaymentMethodCommand) {
        commandHandler.lockAsAdmin(command.workspaceId, command.userId)
        val root = commandHandler.lockRoot(command.workspaceId) ?: throw BillingPaymentMethodNotFoundException()
        val subscriptionId = requireNotNull(root.id)
        val method = methods.findByIdForUpdate(command.methodId)?.takeIf { it.subscriptionId == subscriptionId }
            ?: throw BillingPaymentMethodNotFoundException()
        if (method.keyDeletionRequestedAt != null || method.billingKeyCiphertext == null) return
        val live = root.status == SubscriptionStatus.ACTIVE && !root.cancelAtPeriodEnd
        if (live && method.status == MethodStatus.ACTIVE) throw BillingMethodInUseException()
        methods.save(method.apply { requestKeyDeletion(clock.instant()) })
        log.info(
            "결제 수단 삭제 접수 완료: workspaceId={}, userId={}, methodId={}",
            command.workspaceId,
            command.userId,
            command.methodId,
        )
    }
}
