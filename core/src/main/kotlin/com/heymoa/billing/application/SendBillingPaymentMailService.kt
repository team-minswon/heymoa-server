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

/**
 * 큐에서 받은 결제 완료·환불 완료·결제 미승인·갱신 미승인 메일 한 통을 보낸다(APP-1560·APP-1600·APP-1623). 보내기 직전에 결제 행과 받는 사람을 다시 읽는다 — 봉투에는 식별자와 결과 TX 의
 * 사실(구독이 끝났나)만 있다. 필수 안내라 알림 설정과 관계없이 보내고, 탈퇴한 사람에게는 보내지 않는다(주소가 자리표시다). 받는 사람은 결제자이고
 * 공간을 떠났어도 보낸다(돈을 낸 사람의 거래 안내다). 공간 이름은 지금 이름, 공간이 지워졌으면 구독의 이름 스냅샷이다.
 *
 * **이 서비스는 결제 상태를 바꾸지 않는다.** 읽기 전용 TX 이고 PG 를 부르지 않는다. 받는 주소 탓 거절은 건너뜀으로 끝내고, 그 밖의 실패는 던져
 * 큐가 재배달하게 한다 — 실패해도 결과 TX 는 이미 커밋돼 있다.
 */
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

    /**
     * [kind] 는 [MailKind.PAYMENT_COMPLETED]·[MailKind.PAYMENT_NOT_APPROVED](참조 id = 시도 id), [MailKind.PAYMENT_REFUNDED](참조 id = 환불 id),
     * [MailKind.PAYMENT_DECLINED](참조 id = 갱신 cycle id)다.
     */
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
        withLogContext(LogContext.WORKSPACE_ID to email.second) { send(email.first, recipientUserId) }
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
            ) to root.workspaceId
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
                // 보상 환불은 권한을 준 적 없는 결제라 「Pro 종료」가 아니다. 두 갈래까지만 둔다
                outcome = when {
                    refund.origin == RefundOrigin.COMPENSATION -> PaymentRefundedEmail.Outcome.AUTO_CANCELED
                    proEnded -> PaymentRefundedEmail.Outcome.PRO_ENDED
                    else -> null
                },
                testPayment = cycle.planSnapshot.testPaymentNotice != null,
                billingUrl = billingUrl(MailKind.PAYMENT_REFUNDED),
                language = language,
            ) to root.workspaceId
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
                // 다시 결제하러 가는 메일이라 내 결제 내역이 아니라 그 공간의 요금제 탭으로 보낸다
                billingUrl = WebLinks.fromMail(
                    WebLinks.workspacePlans(web.baseUrl, root.workspaceId),
                    MailKind.PAYMENT_NOT_APPROVED,
                ),
                language = language,
            ) to root.workspaceId
        }

    /** 받는 사람은 공간 ADMIN 이다. 보내기 전에 구독이 아직 미납 유예이고 그 갱신 cycle 이 열려 있는지 다시 본다 — 그새 이어졌거나 끝났으면 건너뛴다. */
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
            ) to root.workspaceId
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

    /** PG 가 이미 가린 카드사·번호 표시값을 한 줄로. 둘 다 없으면 결제 수단 줄을 그리지 않는다. */
    private fun cardLabel(card: MaskedCard): String? =
        listOfNotNull(card.issuer, card.number).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null }
}
