package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleKind
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.Subscription
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.WebLinks
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.application.email.mailLanguage
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.shared.infra.WebProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.WorkspaceRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class SendBillingPaymentMailService(
    private val attempts: PaymentAttemptRepository,
    private val refunds: RefundRepository,
    private val cycles: CycleRepository,
    private val subscriptions: SubscriptionRepository,
    private val methods: PaymentMethodRepository,
    private val workspaces: WorkspaceRepository,
    private val users: UserRepository,
    private val emailSendPort: EmailSendPort,
    private val mailMetrics: MailMetrics,
    private val web: WebProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(readOnly = true)
    operator fun invoke(kind: MailKind, referenceId: String, recipientUserId: String, proEnded: Boolean = false) {
        val user = users.findById(recipientUserId)?.takeUnless { it.isDeleted }
        val email = user?.let {
            when (kind) {
                MailKind.PAYMENT_COMPLETED -> completed(referenceId, it.email, mailLanguage(it.language))
                MailKind.PAYMENT_REFUNDED -> refunded(referenceId, it.email, mailLanguage(it.language), proEnded)
                MailKind.PAYMENT_NOT_APPROVED -> notApproved(referenceId, it.email, mailLanguage(it.language))
                MailKind.PAYMENT_DECLINED -> declined(referenceId, it.email, mailLanguage(it.language))
                else -> error("결제 메일이 아닙니다: $kind")
            }
        }
        if (email == null) return skip(kind, referenceId, recipientUserId, "unavailable")
        withLogContext(LogContext.WORKSPACE_ID to email.workspaceId) { send(email.message, recipientUserId) }
    }

    private fun completed(attemptId: String, to: String, language: Language) =
        attempts.findById(attemptId)?.takeIf { it.status == AttemptStatus.SUCCEEDED }?.let { attempt ->
            val cycle = requireNotNull(cycles.findById(attempt.cycleId))
            val root = requireNotNull(subscriptions.findById(attempt.subscriptionId))
            val period = requireNotNull(cycle.period) { "승인 확정된 회차에 기간이 없습니다: ${cycle.id}" }
            PaymentCompletedEmail(
                attemptId = attemptId,
                to = to,
                workspaceName = workspaceName(root),
                productName = attempt.orderName,
                amountKrw = attempt.amountKrw,
                paidAt = requireNotNull(attempt.approvedAt),
                period = period,
                nextChargeAt = period.end.takeUnless { root.cancelAtPeriodEnd },
                cardLabel = methods.findById(attempt.paymentMethodId)?.maskedCard?.let(::cardLabel),
                receiptUrl = attempt.receiptUrl,
                testPayment = cycle.planSnapshot.testPaymentNotice != null,
                billingUrl = billingUrl(MailKind.PAYMENT_COMPLETED),
                termsUrl = WebLinks.termsRefund(web.baseUrl, language),
                language = language,
            ).let { PaymentMail(it, root.workspaceId) }
        }

    private fun refunded(refundId: String, to: String, language: Language, proEnded: Boolean) =
        refunds.findById(refundId)?.takeIf { it.status == RefundStatus.SUCCEEDED }?.let { refund ->
            val attempt = requireNotNull(attempts.findById(refund.paymentAttemptId))
            val cycle = requireNotNull(cycles.findById(attempt.cycleId))
            val root = requireNotNull(subscriptions.findById(refund.subscriptionId))
            PaymentRefundedEmail(
                refundId = refundId,
                to = to,
                workspaceName = workspaceName(root),
                amountKrw = refund.amountKrw,
                refundedAt = requireNotNull(refund.completedAt),
                paidAt = attempt.approvedAt,
                outcome = when {
                    refund.origin == RefundOrigin.COMPENSATION -> PaymentRefundedEmail.Outcome.AUTO_CANCELED
                    proEnded -> PaymentRefundedEmail.Outcome.PRO_ENDED
                    else -> null
                },
                testPayment = cycle.planSnapshot.testPaymentNotice != null,
                billingUrl = billingUrl(MailKind.PAYMENT_REFUNDED),
                language = language,
            ).let { PaymentMail(it, root.workspaceId) }
        }

    private fun notApproved(attemptId: String, to: String, language: Language) =
        attempts.findById(attemptId)?.takeIf { it.status == AttemptStatus.FAILED }?.let { attempt ->
            val cycle = requireNotNull(cycles.findById(attempt.cycleId))
            if (cycle.kind != CycleKind.PURCHASE) return@let null
            val root = requireNotNull(subscriptions.findById(attempt.subscriptionId))
            PaymentNotApprovedEmail(
                attemptId = attemptId,
                to = to,
                workspaceName = workspaceName(root),
                productName = attempt.orderName,
                amountKrw = attempt.amountKrw,
                testPayment = cycle.planSnapshot.testPaymentNotice != null,
                billingUrl = WebLinks.fromMail(
                    WebLinks.workspacePlans(web.baseUrl, root.workspaceId),
                    MailKind.PAYMENT_NOT_APPROVED,
                ),
                language = language,
            ).let { PaymentMail(it, root.workspaceId) }
        }

    private fun declined(cycleId: String, to: String, language: Language) =
        cycles.findById(cycleId)?.takeIf { it.status == CycleStatus.OPEN }?.let { cycle ->
            val root = requireNotNull(subscriptions.findById(cycle.subscriptionId))
            val graceEndsAt = root.pastDueEndsAt ?: return@let null
            PaymentDeclinedEmail(
                cycleId = cycleId,
                to = to,
                workspaceName = workspaceName(root),
                amountKrw = cycle.planSnapshot.amountKrw,
                graceEndsAt = graceEndsAt,
                testPayment = cycle.planSnapshot.testPaymentNotice != null,
                billingUrl = WebLinks.fromMail(
                    WebLinks.workspacePlans(web.baseUrl, root.workspaceId),
                    MailKind.PAYMENT_DECLINED,
                ),
                language = language,
                autoRetry = root.autoRetryAt != null,
            ).let { PaymentMail(it, root.workspaceId) }
        }

    private fun send(email: EmailMessage, recipientUserId: String) {
        try {
            emailSendPort.send(email)
        } catch (e: EmailRejectedException) {
            mailMetrics.failed(email.kind)
            if (!e.byRecipient) throw e
            return skip(email.kind, email.referenceId, recipientUserId, "recipient_invalid")
        } catch (e: Exception) {
            mailMetrics.failed(email.kind)
            throw e
        }
        mailMetrics.sent(email.kind)
        log.info(
            "결제 메일 발송 완료: kind={}, referenceId={}, targetUserId={}",
            email.kind,
            email.referenceId,
            recipientUserId,
        )
    }

    private fun skip(kind: MailKind, referenceId: String, recipientUserId: String, reason: String) {
        log.info(
            "결제 메일 발송 건너뜀: kind={}, referenceId={}, targetUserId={}, reason={}",
            kind,
            referenceId,
            recipientUserId,
            reason,
        )
    }

    private fun workspaceName(root: Subscription) =
        workspaces.findById(root.workspaceId)?.name ?: root.workspaceNameSnapshot

    private fun billingUrl(kind: MailKind) = WebLinks.fromMail(WebLinks.myPayments(web.baseUrl), kind)

    private fun cardLabel(card: MaskedCard): String? =
        listOfNotNull(card.issuer, card.number).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null }

    private class PaymentMail(val message: EmailMessage, val workspaceId: String)
}
