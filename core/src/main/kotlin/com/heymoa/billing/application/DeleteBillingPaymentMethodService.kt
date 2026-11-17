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
