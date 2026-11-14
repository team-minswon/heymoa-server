package com.heymoa.billing.application

import com.heymoa.billing.application.dto.ChargeResolution
import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.application.dto.ResolveChargeAttemptCommand
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingOutboxEvent
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.billing.infra.email.PaymentCompletedEmailContent
import com.heymoa.billing.infra.email.PaymentDeclinedEmailContent
import com.heymoa.billing.infra.email.PaymentNotApprovedEmailContent
import com.heymoa.billing.infra.email.PaymentRefundedEmailContent
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.outbox.domain.OutboxEventStatus
import com.heymoa.shared.domain.MailKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.Operators
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Cancel
import com.heymoa.support.billing.ScriptedBillingProvider.CancelEffect
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.billing.ScriptedBillingProvider.Effect
import com.heymoa.support.billing.ScriptedTransactionSource
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.outbox.OutboxDrain
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.LeaveWorkspaceService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * 결제 완료·환불 완료 메일(APP-1560). 의도는 승인·환불을 처음 확정하는 결과 TX 한 곳에서만 아웃박스 행으로 남고(시도·환불 하나에 한 행),
 * 결과가 롤백되면 같이 없으며, 발송이 실패해도 결제 상태는 그대로이고 아웃박스가 다시 보낸다. 받는 사람은 결제자 한 명이다.
 */
class SendBillingPaymentMailServiceIT(
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val applyChargeResultHandler: ApplyChargeResultHandler,
    private val resolveChargeAttemptService: ResolveChargeAttemptService,
    private val requestOperatorRefundService: RequestOperatorRefundService,
    private val leaveWorkspaceService: LeaveWorkspaceService,
    private val collectTransactions: CollectTransactionsService,
    private val collectionTick: RunTransactionCollectionTickService,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val grants: EntitlementGrantRepository,
    private val users: UserRepository,
    private val operators: Operators,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val source: ScriptedTransactionSource,
    private val sender: RecordingInvitationEmailSender,
    private val completedContent: PaymentCompletedEmailContent,
    private val refundedContent: PaymentRefundedEmailContent,
    private val notApprovedContent: PaymentNotApprovedEmailContent,
    private val declinedContent: PaymentDeclinedEmailContent,
    private val sendBillingPaymentMailService: SendBillingPaymentMailService,
    private val outbox: OutboxEventStore,
    private val drain: OutboxDrain,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() {
        pg.reset()
        source.reset()
        sender.reset()
    }

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `첫 구매와 갱신 승인은 시도마다 결제 완료 의도 하나를 남기고 같은 승인을 다시 반영해도 늘지 않으며 결제자에게만 간다`() {
        val team = scenario.team(admins = 2)
        val first = purchase(team, Charge.APPROVE)
        val end = requireNotNull(rootOf(team).currentPeriod).end
        assertThat(runBillingRenewalTickService(end)).isEqualTo(1)
        runBillingTickService(end + Duration.ofMinutes(1))
        val renewal = attempts.findAllByCycleId(requireNotNull(rootOf(team).currentPaidCycleId)).single()
        // 이미 SUCCEEDED 인 시도에 같은 승인이 또 와도(복구·대사 재조회) 의도를 더 남기지 않는다
        applyChargeResultHandler.apply(
            requireNotNull(first.id),
            first.claimGeneration,
            ChargeApproved(requireNotNull(attemptOf(first).paymentKey), Instant.now(), first.amountKrw),
            Instant.now(),
        )

        assertThat(completedRows().map { it.aggregateId }).containsExactly(first.id, renewal.id)
        assertThat(completedRows().map { it.payload["recipientUserId"] }).containsOnly(team.adminId)
        drain()

        val mails = sender.sent.filterIsInstance<PaymentCompletedEmail>()
        assertThat(mails.map { it.attemptId }).containsExactly(first.id, renewal.id)
        assertThat(mails.map { it.to }).containsOnly(emailOf(team.adminId))
        val mail = mails.first()
        val paid = attemptOf(first)
        assertThat(mail.amountKrw).isEqualTo(paid.amountKrw)
        assertThat(mail.productName).isEqualTo(paid.orderName)
        assertThat(mail.paidAt).isEqualTo(paid.approvedAt)
        assertThat(mail.period.end).isEqualTo(end)
        assertThat(mail.nextChargeAt).isEqualTo(end)
        assertThat(mail.workspaceName).isEqualTo(team.name)
        assertThat(mail.billingUrl).contains("/settings/payments?").contains("utm_campaign=payment-completed")
        assertThat(mail.termsUrl).endsWith("/terms#section-13")
        // 시험 PG 는 실제로 청구하지 않는다고 선언한다
        assertThat(mail.testPayment).isTrue()
        assertNoSecrets(mail.toString() + completedContent.render(mail).let { it.html + it.text }, paid)
    }

    @Test
    fun `복구 조회·거래 대사·운영자 확정 어느 길로 승인이 확정돼도 시도마다 결제 완료 의도는 하나다`() {
        // 복구 조회
        val recovered = scenario.team()
        val lost = purchase(recovered, Charge.LOSE_RESPONSE)
        val start = Instant.now()
        recoverBillingTickService(start + Duration.ofMinutes(5))
        recoverBillingTickService(start + Duration.ofMinutes(10))
        // 거래 대사 — 응답을 잃은 승인이 목록에 있다
        val reconciled = scenario.team()
        // 앞 결과 불명이 건 승인 전송 보류(연속 n 번째면 n 분)가 지난 tick 으로 보낸다
        val listed = purchase(reconciled, Charge.LOSE_RESPONSE, Duration.ofMinutes(15))
        val approved = requireNotNull(pg.approvals[Effect(listed.orderId, listed.amountKrw)])
        source.add(
            "t1",
            ScriptedTransactionSource.closedDay(),
            "DONE",
            listed.amountKrw,
            approved.paymentKey,
            listed.orderId,
        )
        collectTransactions()
        collectionTick()
        // 운영자 확정 — 결과 불명으로 수동 확인이 선 시도
        val resolved = scenario.team()
        val reviewed = purchase(resolved, Charge.UNKNOWN_NO_EFFECT, Duration.ofMinutes(20))
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET requires_manual_review = true WHERE id = ?",
            reviewed.id,
        )
        val operatorId = resolved.adminIds.first().also(operators::allow)
        resolveChargeAttemptService(
            ResolveChargeAttemptCommand(
                operatorId,
                requireNotNull(reviewed.id),
                ChargeResolution.APPROVED,
                "pay_operator_confirmed",
                "PG 관리 화면에서 승인 확인",
                "resolve-1",
            ),
        )

        listOf(lost, listed, reviewed).forEach { assertThat(attemptOf(it).status).isEqualTo(AttemptStatus.SUCCEEDED) }
        assertThat(completedRows().map { it.aggregateId }).containsExactlyInAnyOrder(lost.id, listed.id, reviewed.id)
        drain()
        assertThat(sender.sent.filterIsInstance<PaymentCompletedEmail>().map { it.attemptId })
            .containsExactlyInAnyOrder(lost.id, listed.id, reviewed.id)
    }

    @Test
    fun `권한을 줄 수 없어 자동 전액 취소로 간 승인은 결제 완료 없이 자동 취소 문장의 환불 완료만 결제자에게 간다`() {
        val team = scenario.team(admins = 2)
        pg.nextCharge(Charge.HOLD)
        scenario.completed(team)
        val tick = CompletableFuture.supplyAsync { runBillingTickService(Instant.now()) }
        pg.awaitHeld()
        leaveWorkspaceService(team.workspaceId, team.adminId, team.name)
        pg.release()
        tick.get(20, TimeUnit.SECONDS)
        runBillingTickService()

        assertThat(completedRows()).isEmpty()
        assertThat(refundedRows()).hasSize(1)
        drain()
        val mail = sender.sent.filterIsInstance<PaymentRefundedEmail>().single()
        assertThat(sender.sent.filterIsInstance<PaymentCompletedEmail>()).isEmpty()
        assertThat(mail.to).isEqualTo(emailOf(team.adminId))
        assertThat(mail.outcome).isEqualTo(PaymentRefundedEmail.Outcome.AUTO_CANCELED)
        // 공간을 떠난 결제자도 열 수 있게 버튼은 워크스페이스 주소가 아닌 개인 결제 내역이다
        assertThat(mail.billingUrl).contains("/settings/payments?").doesNotContain("/w/")
        assertThat(refundedContent.render(mail).let { it.html + it.text }).doesNotContain(team.workspaceId)
        assertThat(refundedContent.render(mail).text).contains("결제를 Pro 이용에 반영할 수 없어 전액 취소했습니다.")
    }

    @Test
    fun `문의 환불과 대사 환불은 환불마다 환불 완료 의도 하나이고 구독이 끝난 환불만 Pro 종료 문장을 싣는다`() {
        // 문의 환불 — 지금 유료 결제라 구독이 끝난다
        val asked = scenario.team()
        val paid = purchase(asked, Charge.APPROVE)
        pg.nextCancel(Cancel.COMPLETE)
        requestOperatorRefundService(
            RequestOperatorRefundCommand(
                asked.adminId.also(operators::allow),
                requireNotNull(paid.id),
                "문의로 환불",
                "refund-${paid.id}",
            ),
        )
        runBillingTickService()
        // 대사 환불 — 갱신 뒤 지난 결제가 상점 화면에서 취소됐다. 지금 구독은 그대로다
        val external = scenario.team()
        val old = purchase(external, Charge.APPROVE)
        val end = requireNotNull(rootOf(external).currentPeriod).end
        runBillingRenewalTickService(end)
        runBillingTickService(end + Duration.ofSeconds(1))
        pg.cancels[CancelEffect(old.orderId, old.amountKrw)] = CancelCompleted("tx-ext-old", Instant.now())
        source.add(
            "tx-ext-old",
            ScriptedTransactionSource.closedDay(),
            "CANCELED",
            old.amountKrw,
            requireNotNull(attemptOf(old).paymentKey),
            old.orderId,
        )
        collectTransactions()
        collectionTick()

        assertThat(rootOf(asked).status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(rootOf(external).status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(refundedRows().map { it.payload["proEnded"] }).containsExactlyInAnyOrder(true, false)
        drain()
        val mails = sender.sent.filterIsInstance<PaymentRefundedEmail>().associateBy { it.to }
        val endedMail = requireNotNull(mails[emailOf(asked.adminId)])
        assertThat(endedMail.outcome).isEqualTo(PaymentRefundedEmail.Outcome.PRO_ENDED)
        assertThat(endedMail.amountKrw).isEqualTo(paid.amountKrw)
        assertThat(endedMail.paidAt).isEqualTo(attemptOf(paid).approvedAt)
        assertThat(requireNotNull(mails[emailOf(external.adminId)]).outcome).isNull()
        assertNoSecrets(endedMail.toString() + refundedContent.render(endedMail).let { it.html + it.text }, paid)
    }

    @Test
    fun `결과 TX 가 커밋에서 실패하면 승인·지급·메일 의도가 함께 롤백되고 복구가 다시 반영하면 의도는 하나다`() {
        val team = scenario.team()
        val lost = purchase(team, Charge.LOSE_RESPONSE)
        val approval = pg.approvals.values.single()
        // 의도 행을 넣은 뒤 커밋 시점에 터지는 지연 제약 트리거 — 결과 TX 안의 모든 쓰기가 끝난 다음에 실패시킨다
        jdbcTemplate.execute(
            "CREATE FUNCTION app1560_fail() RETURNS trigger AS \$\$ BEGIN RAISE EXCEPTION 'app1560'; END \$\$ LANGUAGE plpgsql",
        )
        jdbcTemplate.execute(
            "CREATE CONSTRAINT TRIGGER app1560_fail AFTER INSERT ON outbox_events DEFERRABLE INITIALLY DEFERRED " +
                "FOR EACH ROW WHEN (NEW.event_type = 'PAYMENT_COMPLETED_MAIL_REQUESTED') EXECUTE FUNCTION app1560_fail()",
        )
        try {
            assertThatThrownBy {
                applyChargeResultHandler.apply(requireNotNull(lost.id), lost.claimGeneration, approval, Instant.now())
            }.isInstanceOf(Exception::class.java)
        } finally {
            jdbcTemplate.execute("DROP TRIGGER app1560_fail ON outbox_events")
            jdbcTemplate.execute("DROP FUNCTION app1560_fail()")
        }

        assertThat(attemptOf(lost).status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(lost.id))).isNull()
        assertThat(rootOf(team).status).isNotEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(completedRows()).isEmpty()

        recoverBillingTickService(Instant.now() + Duration.ofMinutes(5))

        assertThat(attemptOf(lost).status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(completedRows().map { it.aggregateId }).containsExactly(lost.id)
    }

    @Test
    fun `발송이 실패하면 결제 상태는 그대로이고 아웃박스가 다음 시도에 다시 보내 한 통이 간다`() {
        val team = scenario.team()
        val paid = purchase(team, Charge.APPROVE)
        sender.failNextSend(IllegalStateException("SES 불가"))

        drain()

        val failed = completedRows().single()
        assertThat(failed.status).isEqualTo(OutboxEventStatus.PENDING)
        assertThat(failed.retryCount).isEqualTo(1)
        assertThat(sender.sent.filterIsInstance<PaymentCompletedEmail>()).isEmpty()
        assertThat(attemptOf(paid).status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(paid.id))).isNotNull()

        // 백오프가 지난 것으로 당긴다
        jdbcTemplate.update(
            "UPDATE outbox_events SET next_attempt_at = now() - interval '1 second' WHERE id = ?",
            failed.id,
        )
        drain()

        assertThat(completedRows().single().status).isEqualTo(OutboxEventStatus.PUBLISHED)
        assertThat(sender.sent.filterIsInstance<PaymentCompletedEmail>().map { it.attemptId }).containsExactly(paid.id)
        assertThat(attemptOf(paid).status).isEqualTo(AttemptStatus.SUCCEEDED)
    }

    @Test
    fun `첫 구매가 바로 거절되면 결과 화면이 알리므로 미승인 메일 의도를 남기지 않는다`() {
        val team = scenario.team()
        val declined = purchase(team, Charge.DECLINE)

        assertThat(attemptOf(declined).status).isEqualTo(AttemptStatus.FAILED)
        assertThat(notApprovedRows()).isEmpty()
    }

    @Test
    fun `결과 불명이던 첫 구매를 조회가 거절로 확정하면 미승인 의도 하나를 남기고 같은 거절을 다시 반영해도 늘지 않으며 결제자에게 간다`() {
        val team = scenario.team(admins = 2)
        val lost = purchase(team, Charge.UNKNOWN_THEN_DECLINED)
        assertThat(attemptOf(lost).status).isEqualTo(AttemptStatus.UNKNOWN)

        recoverBillingTickService(Instant.now() + Duration.ofMinutes(5))
        val failed = attemptOf(lost)
        applyChargeResultHandler.apply(
            requireNotNull(lost.id),
            failed.claimGeneration,
            ChargeDeclined("REJECT_CARD_PAYMENT"),
            Instant.now(),
        )

        assertThat(failed.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(notApprovedRows().map { it.aggregateId }).containsExactly(lost.id)
        assertThat(notApprovedRows().single().payload["recipientUserId"]).isEqualTo(team.adminId)
        drain()

        val mail = sender.sent.filterIsInstance<PaymentNotApprovedEmail>().single()
        assertThat(mail.attemptId).isEqualTo(lost.id)
        assertThat(mail.to).isEqualTo(emailOf(team.adminId))
        assertThat(mail.workspaceName).isEqualTo(team.name)
        assertThat(mail.productName).isEqualTo(failed.orderName)
        assertThat(mail.amountKrw).isEqualTo(failed.amountKrw)
        assertThat(mail.testPayment).isTrue()
        assertThat(mail.billingUrl)
            .contains("/w/${team.workspaceId}?settings=billing&")
            .contains("utm_campaign=payment-not-approved")
        val rendered = notApprovedContent.render(mail).let { it.html + it.text }
        assertNoSecrets(mail.toString() + rendered, failed)
        assertThat(rendered).doesNotContain("REJECT_CARD_PAYMENT")
    }

    @Test
    fun `결과 불명이던 첫 구매를 운영자가 미승인으로 확정하면 미승인 의도 하나를 남긴다`() {
        val team = scenario.team()
        val unknown = purchase(team, Charge.UNKNOWN_NO_EFFECT)
        assertThat(attemptOf(unknown).status).isEqualTo(AttemptStatus.UNKNOWN)

        resolveChargeAttemptService(
            ResolveChargeAttemptCommand(
                team.adminId.also(operators::allow),
                requireNotNull(unknown.id),
                ChargeResolution.NOT_APPROVED,
                null,
                "PG 관리 화면에서 미승인 확인",
                "resolve-not-approved",
            ),
        )

        assertThat(attemptOf(unknown).status).isEqualTo(AttemptStatus.FAILED)
        assertThat(notApprovedRows().map { it.aggregateId }).containsExactly(unknown.id)
        drain()
        assertThat(sender.sent.filterIsInstance<PaymentNotApprovedEmail>().map { it.attemptId })
            .containsExactly(unknown.id)
    }

    /**
     * APP-1623. 갱신 거절은 첫 구매 미승인 메일이 아니라 ADMIN 마다 갱신 미승인 메일이다. 본문은 유예 끝 시각을 싣고 버튼은 그 공간의 요금제 탭이다.
     * 보내기 전에 미납 유예가 아니게 됐으면(유예가 끝남) 건너뛴다.
     */
    @Test
    fun `결과 불명이던 갱신이 거절로 확정되면 ADMIN 마다 갱신 미승인 메일이 가고 유예가 끝난 뒤의 봉투는 건너뛴다`() {
        val team = scenario.team(admins = 2)
        purchase(team, Charge.APPROVE)
        val end = requireNotNull(rootOf(team).currentPeriod).end
        pg.nextCharge(Charge.UNKNOWN_THEN_DECLINED)
        runBillingRenewalTickService(end)
        runBillingTickService(end + Duration.ofMinutes(1))

        recoverBillingTickService(end + Duration.ofMinutes(10))

        val pastDue = rootOf(team)
        assertThat(pastDue.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(notApprovedRows()).isEmpty()
        val rows = rows(BillingOutboxEvent.PAYMENT_DECLINED_MAIL_REQUESTED)
        assertThat(rows.map { it.payload["recipientUserId"] }).containsExactlyInAnyOrderElementsOf(team.adminIds)
        drain()

        val mails = sender.sent.filterIsInstance<PaymentDeclinedEmail>()
        assertThat(mails.map { it.to }).containsExactlyInAnyOrderElementsOf(team.adminIds.map(::emailOf))
        val mail = mails.first()
        assertThat(mail.cycleId).isEqualTo(rows.first().aggregateId)
        assertThat(mail.graceEndsAt).isEqualTo(pastDue.pastDueEndsAt)
        assertThat(mail.workspaceName).isEqualTo(team.name)
        assertThat(mail.billingUrl)
            .contains("/w/${team.workspaceId}?settings=billing&")
            .contains("utm_campaign=payment-declined")
        val rendered = declinedContent.render(mail).let { it.subject + it.html + it.text }
        assertThat(rendered).doesNotContain("REJECT")

        runBillingRenewalTickService(requireNotNull(pastDue.pastDueEndsAt))
        sender.reset()
        sendBillingPaymentMailService(MailKind.PAYMENT_DECLINED, mail.cycleId, team.adminId)
        assertThat(sender.sent).isEmpty()
    }

    @Test
    fun `미승인 메일은 거절로 확정된 첫 구매 시도에만 보내고 승인된 시도면 건너뛴다`() {
        val team = scenario.team()
        val paid = purchase(team, Charge.APPROVE)

        sendBillingPaymentMailService(MailKind.PAYMENT_NOT_APPROVED, requireNotNull(paid.id), team.adminId)

        assertThat(sender.sent.filterIsInstance<PaymentNotApprovedEmail>()).isEmpty()
    }

    private fun purchase(team: BillingScenario.Team, script: Charge, later: Duration = Duration.ZERO): PaymentAttempt {
        pg.nextCharge(script)
        scenario.completed(team)
        runBillingTickService(Instant.now() + later)
        val attemptId = jdbcTemplate.queryForObject(
            "SELECT id FROM billing_payment_attempts WHERE subscription_id = ?",
            String::class.java,
            rootOf(team).id,
        )
        return requireNotNull(attempts.findById(requireNotNull(attemptId)))
    }

    private fun rootOf(team: BillingScenario.Team) = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))

    private fun attemptOf(attempt: PaymentAttempt) = requireNotNull(attempts.findById(requireNotNull(attempt.id)))

    private fun emailOf(userId: String) = requireNotNull(users.findById(userId)).email

    private fun completedRows(): List<OutboxEvent> = rows(BillingOutboxEvent.PAYMENT_COMPLETED_MAIL_REQUESTED)

    private fun refundedRows(): List<OutboxEvent> = rows(BillingOutboxEvent.PAYMENT_REFUNDED_MAIL_REQUESTED)

    private fun notApprovedRows(): List<OutboxEvent> = rows(BillingOutboxEvent.PAYMENT_NOT_APPROVED_MAIL_REQUESTED)

    private fun rows(type: BillingOutboxEvent) =
        outbox.findAll().filter { it.eventType == type.name }.sortedBy { it.id }

    /** 메일 값·본문에 카드 번호·빌링키·주문번호가 없다. 결제 키는 PG 영수증 주소가 싣고 있어(받는 사람이 결제자다) 보지 않는다. */
    private fun assertNoSecrets(rendered: String, attempt: PaymentAttempt) {
        val billingKeys = pg.sentCharges.map { it.billingKey.reveal() }
        assertThat(billingKeys).isNotEmpty()
        (billingKeys + BillingScenario.CARD_NUMBER + attempt.orderId)
            .forEach { assertThat(rendered).doesNotContain(it) }
    }
}
