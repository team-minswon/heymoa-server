package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingOutboxEvent
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.application.ProductEventName
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.RecordedProductEvents
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.log.LogCapture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant

class ChargeAttemptHandlerIT(
    private val runBillingTickService: RunBillingTickService,
    private val recoverBillingChargeTickService: RecoverBillingChargeTickService,
    private val applyChargeResultHandler: ApplyChargeResultHandler,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val cycles: CycleRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val events: RecordedProductEvents,
    private val outbox: OutboxEventStore,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() {
        pg.reset()
        events.clear()
    }

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `첫 구매라도 첫 전송 60초 전의 못 찾음에는 망취소를 부르지 않고 60초에 다시 본다`() {
        val (team, sent) = lostPurchase(Charge.UNKNOWN_NO_EFFECT)

        recoverBillingChargeTickService(sent + Duration.ofSeconds(30))
        recoverBillingChargeTickService(sent + Duration.ofSeconds(57))

        assertThat(pg.findRequests.get()).isEqualTo(2)
        assertThat(pg.netCancelRequests.get()).isZero()
        assertThat(onlyAttempt(team).status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(onlyAttempt(team).netCancelRequestedAt).isNull()
        assertThat(onlyAttempt(team).nextAttemptAt).isEqualTo(sent + Duration.ofSeconds(60))
    }

    @Test
    fun `응답을 잃은 승인은 30초 직후 조회가 승인이면 망취소 없이 승인으로 반영한다`() {
        val (team, sent) = lostPurchase(Charge.LOSE_RESPONSE)

        recoverBillingChargeTickService(sent + Duration.ofSeconds(30))

        assertThat(onlyAttempt(team).status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(pg.netCancelRequests.get()).isZero()
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
    }

    @Test
    fun `60초 뒤 못 찾음이면 망취소 의도를 남기고 한 번 부르며 없음이면 거절로 닫아 미승인 메일 하나와 다시 사기를 연다`() {
        val (team, sent) = lostPurchase(Charge.UNKNOWN_NO_EFFECT)
        recoverBillingChargeTickService(sent + Duration.ofSeconds(30))
        recoverBillingChargeTickService(sent + Duration.ofSeconds(55))

        LogCapture(ChargeAttemptHandler::class).use { log ->
            recoverBillingChargeTickService(sent + Duration.ofSeconds(60))
            assertThat(log.lines("결제 망취소 응답 완료")).singleElement().asString()
                .contains("orderId=${onlyAttempt(team).orderId}", "result=NotFound")
        }

        val failed = onlyAttempt(team)
        assertThat(failed.netCancelRequestedAt).isNotNull()
        assertThat(pg.netCancelRequests.get()).isEqualTo(1)
        assertThat(pg.sentNetCancels.single().orderId).isEqualTo(failed.orderId)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(failed.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(failed.errorCode).isEqualTo(ChargeAttemptHandler.NET_CANCEL_NOT_FOUND)
        assertThat(requireNotNull(cycles.findById(failed.cycleId)).status).isEqualTo(CycleStatus.ABANDONED)
        assertThat(notApprovedRows().map { it.aggregateId }).containsExactly(failed.id)
        assertThat(
            events.events.filter {
                it.name == ProductEventName.BILLING_PAYMENT_DECLINED
            }.map { it.properties["reason"] },
        ).containsExactly("not_found")

        applyChargeResultHandler.apply(
            requireNotNull(failed.id),
            failed.claimGeneration,
            ChargeDeclined(ChargeAttemptHandler.NET_CANCEL_NOT_FOUND),
            Instant.now(),
        )
        recoverBillingChargeTickService(sent + Duration.ofMinutes(5))
        assertThat(notApprovedRows()).hasSize(1)
        assertThat(events.events.filter { it.name == ProductEventName.BILLING_PAYMENT_DECLINED }).hasSize(1)
        assertThat(pg.netCancelRequests.get()).isEqualTo(1)

        pg.nextCharge(Charge.APPROVE)
        scenario.completed(team)
        runBillingTickService(Instant.now() + PAUSE_OVER)
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.ACTIVE)
    }

    @Test
    fun `망취소가 조회가 놓친 승인을 취소하면 다시 조회한 취소된 승인으로 권한 없이 보상 환불을 끝내고 다시 사기를 연다`() {
        assertCanceledApprovalCompensated(null)
    }

    @Test
    fun `망취소가 이미 취소라고 답해도 다시 조회한 취소된 승인으로 같은 길을 간다`() {
        assertCanceledApprovalCompensated(NetCancelResult.AlreadyCanceled)
    }

    @Test
    fun `망취소 답을 모르면 UNKNOWN 으로 두고 다음 회차에 다시 부르며 1시간이 지나면 망취소 없이 자동 조회를 멈춘다`() {
        val (team, sent) = lostPurchase(Charge.UNKNOWN_NO_EFFECT)
        pg.netCancelAnswer = NetCancelResult.Unknown(ProviderUnknownReason.TIMEOUT)

        recoverBillingChargeTickService(sent + Duration.ofSeconds(60))
        assertThat(onlyAttempt(team).status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(onlyAttempt(team).errorCode).isEqualTo(ApplyChargeResultHandler.NOT_FOUND_CODE)
        assertThat(pg.netCancelRequests.get()).isEqualTo(1)

        recoverBillingChargeTickService(sent + Duration.ofMinutes(3))
        assertThat(pg.netCancelRequests.get()).isEqualTo(2)

        recoverBillingChargeTickService(sent + Duration.ofHours(1))
        recoverBillingChargeTickService(sent + Duration.ofHours(2))
        assertThat(pg.netCancelRequests.get()).isEqualTo(2)
        assertThat(pg.findRequests.get()).isEqualTo(3)
        assertThat(onlyAttempt(team).status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(onlyAttempt(team).nextAttemptAt).isNull()
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
    }

    @Test
    fun `조회가 우리 밖에서 이미 취소된 승인을 찾으면 망취소 없이 권한을 주지 않고 보상 환불로 간다`() {
        val (team, sent) = lostPurchase(Charge.LOSE_RESPONSE)
        val effect = pg.approvals.keys.single()
        pg.cancels[ScriptedBillingProvider.CancelEffect(effect.orderId, effect.amountKrw)] =
            CancelCompleted("tx-outside", Instant.now())

        recoverBillingChargeTickService(sent + Duration.ofSeconds(30))
        runBillingTickService(sent + Duration.ofMinutes(2))

        assertThat(pg.netCancelRequests.get()).isZero()
        assertCompensated(team, "tx-outside")
    }

    @Test
    fun `망취소 의도를 남기기 전에 다른 작업자가 시도를 가져갔으면 망취소를 보내지 않는다`() {
        val (team, sent) = lostPurchase(Charge.UNKNOWN_NO_EFFECT)
        pg.onFindCharge = {
            pg.onFindCharge = {}
            jdbcTemplate.update("UPDATE billing_payment_attempts SET claim_generation = claim_generation + 1")
        }

        LogCapture(ChargeAttemptHandler::class).use { log ->
            recoverBillingChargeTickService(sent + Duration.ofSeconds(60))
            assertThat(log.lines("결제 망취소 건너뜀")).singleElement().asString().contains("reason=claim_superseded")
        }

        assertThat(pg.netCancelRequests.get()).isZero()
        assertThat(onlyAttempt(team).netCancelRequestedAt).isNull()
        assertThat(onlyAttempt(team).status).isEqualTo(AttemptStatus.PROCESSING)
    }

    @Test
    fun `망취소 응답을 기다리는 동안 다른 작업자가 시도를 가져가면 그 응답으로 닫지 않고 다음 작업자가 의도를 이어 닫는다`() {
        val (team, sent) = lostPurchase(Charge.UNKNOWN_NO_EFFECT)
        pg.onNetCancel = {
            pg.onNetCancel = {}
            jdbcTemplate.update("UPDATE billing_payment_attempts SET claim_generation = claim_generation + 1")
        }

        LogCapture(ApplyChargeResultHandler::class).use { log ->
            recoverBillingChargeTickService(sent + Duration.ofSeconds(60))
            assertThat(log.lines("결제 승인 결과 무시")).singleElement().asString().contains("reason=claim_superseded")
        }
        val superseded = onlyAttempt(team)
        assertThat(superseded.status).isEqualTo(AttemptStatus.PROCESSING)
        assertThat(superseded.netCancelRequestedAt).isNotNull()

        recoverBillingChargeTickService(sent + Duration.ofMinutes(4))

        val closed = onlyAttempt(team)
        assertThat(pg.netCancelRequests.get()).isEqualTo(2)
        assertThat(closed.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(closed.errorCode).isEqualTo(ChargeAttemptHandler.NET_CANCEL_NOT_FOUND)
        assertThat(notApprovedRows()).hasSize(1)
    }

    @Test
    fun `망취소 의도가 남은 시도의 조회가 승인이면 창 안에서는 망취소를 다시 보내 권한 없이 보상 환불로 닫는다`() {
        val (team, sent) = lostPurchase(Charge.LOSE_RESPONSE)
        requestedNetCancel(team)

        recoverBillingChargeTickService(sent + Duration.ofMinutes(2))
        runBillingTickService(sent + Duration.ofMinutes(3))

        assertThat(pg.netCancelRequests.get()).isEqualTo(1)
        assertCompensated(team, pg.cancels.values.single().transactionKey)
    }

    @Test
    fun `망취소 의도가 남은 시도의 조회가 승인이면 창이 지난 뒤에는 승인으로 반영하고 권한 없이 보상 환불한다`() {
        val (team, sent) = lostPurchase(Charge.LOSE_RESPONSE)
        requestedNetCancel(team)

        LogCapture(ApplyChargeResultHandler::class).use { log ->
            recoverBillingChargeTickService(sent + Duration.ofHours(1))
            assertThat(log.lines("결제 승인 권한 반영 보류")).singleElement().asString()
                .contains("reason=net_cancel_requested")
        }
        runBillingTickService(sent + Duration.ofHours(1) + Duration.ofMinutes(1))

        assertThat(pg.netCancelRequests.get()).isZero()
        assertThat(jdbcTemplate.queryForObject("SELECT reason_code FROM billing_refunds", String::class.java))
            .isEqualTo("NET_CANCEL_REQUESTED")
        assertCompensated(team, pg.cancels.values.single().transactionKey)
    }

    @Test
    fun `망취소 의도가 남은 시도의 조회가 부분 취소면 망취소·지급·환불 없이 수동 확인으로 격리한다`() {
        val (team, sent) = lostPurchase(Charge.LOSE_RESPONSE)
        requestedNetCancel(team)
        pg.approvals.replaceAll { _, approved -> approved.copy(partiallyCanceled = true) }

        recoverBillingChargeTickService(sent + Duration.ofMinutes(2))

        val isolated = onlyAttempt(team)
        assertThat(isolated.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(isolated.requiresManualReview).isTrue()
        assertThat(isolated.errorCode).isEqualTo("PARTIALLY_CANCELED")
        assertThat(pg.netCancelRequests.get()).isZero()
        assertThat(count("billing_entitlement_grants")).isZero()
        assertThat(count("billing_refunds")).isZero()
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.FREE)
    }

    @Test
    fun `망취소 의도가 남은 시도의 조회 금액이 원장과 다르면 망취소·지급·환불 없이 금액 모순으로 격리한다`() {
        val (team, sent) = lostPurchase(Charge.LOSE_RESPONSE)
        requestedNetCancel(team)
        pg.approvals.replaceAll { _, approved -> approved.copy(amountKrw = approved.amountKrw + 1) }

        recoverBillingChargeTickService(sent + Duration.ofMinutes(2))

        val isolated = onlyAttempt(team)
        assertThat(isolated.requiresManualReview).isTrue()
        assertThat(isolated.errorCode).isEqualTo("AMOUNT_MISMATCH")
        assertThat(pg.netCancelRequests.get()).isZero()
        assertThat(count("billing_entitlement_grants")).isZero()
        assertThat(count("billing_refunds")).isZero()
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.FREE)
    }

    @Test
    fun `망취소가 거래 없음으로 닫은 시도에 나중에 승인이 보이면 거절 그대로 두고 권한 없이 보상 환불한다`() {
        val (team, sent) = lostPurchase(Charge.UNKNOWN_NO_EFFECT)
        recoverBillingChargeTickService(sent + Duration.ofSeconds(60))
        val closed = onlyAttempt(team)
        assertThat(closed.errorCode).isEqualTo(ChargeAttemptHandler.NET_CANCEL_NOT_FOUND)
        assertThat(closed.netCancelRequestedAt).isNotNull()
        val approved = ChargeApproved("pay-late", Instant.now(), closed.amountKrw)
        pg.approvals[ScriptedBillingProvider.Effect(closed.orderId, closed.amountKrw)] = approved

        applyChargeResultHandler.apply(requireNotNull(closed.id), closed.claimGeneration, approved, Instant.now())
        runBillingTickService(Instant.now() + PAUSE_OVER)

        val after = onlyAttempt(team)
        assertThat(after.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(after.errorCode).isEqualTo(ChargeAttemptHandler.NET_CANCEL_NOT_FOUND)
        assertThat(after.requiresManualReview).isFalse()
        assertThat(
            jdbcTemplate.queryForMap("SELECT status, origin, reason_code FROM billing_refunds"),
        ).containsEntry("status", RefundStatus.SUCCEEDED.name)
            .containsEntry("origin", RefundOrigin.COMPENSATION.name)
            .containsEntry("reason_code", "APPROVED_AFTER_DECLINE")
        assertThat(count("billing_entitlement_grants")).isZero()
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.FREE)
    }

    private fun requestedNetCancel(team: BillingScenario.Team) = jdbcTemplate.update(
        "UPDATE billing_payment_attempts SET net_cancel_requested_at = now() WHERE id = ?",
        onlyAttempt(team).id,
    )

    private fun assertCanceledApprovalCompensated(answer: NetCancelResult?) {
        val (team, sent) = lostPurchase(Charge.LOSE_RESPONSE)
        pg.lookupVisible = false
        recoverBillingChargeTickService(sent + Duration.ofSeconds(30))
        recoverBillingChargeTickService(sent + Duration.ofSeconds(55))
        pg.netCancelAnswer = answer

        LogCapture(ChargeAttemptHandler::class).use { log ->
            recoverBillingChargeTickService(sent + Duration.ofSeconds(60))
            assertThat(log.lines("결제 망취소 승인 발견")).singleElement().asString()
                .contains("result=${(answer ?: NetCancelResult.Canceled).javaClass.simpleName}")
        }
        runBillingTickService(sent + Duration.ofMinutes(2))

        assertThat(pg.netCancelRequests.get()).isEqualTo(1)
        assertCompensated(team, pg.cancels.values.single().transactionKey)
    }

    private fun assertCompensated(team: BillingScenario.Team, cancelKey: String) {
        val attempt = onlyAttempt(team)
        assertThat(attempt.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(attempt.errorCode).isEqualTo(PaymentAttempt.COMPENSATION_REQUIRED)
        assertThat(attempt.requiresManualReview).isFalse()
        assertThat(count("billing_entitlement_grants")).isZero()
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.FREE)
        assertThat(requireNotNull(cycles.findById(attempt.cycleId)).status).isEqualTo(CycleStatus.REFUNDED)
        assertThat(rows(BillingOutboxEvent.PAYMENT_COMPLETED_MAIL_REQUESTED)).isEmpty()
        assertThat(rows(BillingOutboxEvent.PAYMENT_REFUNDED_MAIL_REQUESTED)).hasSize(1)
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT status, origin, remote_transaction_key, requires_manual_review FROM billing_refunds",
            ),
        ).containsEntry("status", RefundStatus.SUCCEEDED.name)
            .containsEntry("origin", RefundOrigin.COMPENSATION.name)
            .containsEntry("remote_transaction_key", cancelKey)
            .containsEntry("requires_manual_review", false)
        assertThat(pg.cancels).hasSize(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(attempts.existsUnsettledBySubscriptionId(attempt.subscriptionId)).isFalse()

        pg.nextCharge(Charge.APPROVE)
        scenario.completed(team)
        runBillingTickService(Instant.now() + PAUSE_OVER)
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.ACTIVE)
    }

    private fun lostPurchase(script: Charge): Pair<BillingScenario.Team, Instant> {
        val team = scenario.team()
        pg.nextCharge(script)
        scenario.completed(team)
        runBillingTickService(Instant.now())
        val attempt = onlyAttempt(team)
        assertThat(attempt.status).isEqualTo(AttemptStatus.UNKNOWN)
        return team to requireNotNull(attempt.firstDispatchedAt)
    }

    private fun rootOf(team: BillingScenario.Team) = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))

    private fun onlyAttempt(team: BillingScenario.Team): PaymentAttempt = requireNotNull(
        attempts.findById(
            requireNotNull(
                jdbcTemplate.queryForList(
                    "SELECT id FROM billing_payment_attempts WHERE subscription_id = ? ORDER BY created_at",
                    String::class.java,
                    rootOf(team).id,
                ).first(),
            ),
        ),
    )

    private fun notApprovedRows() = rows(BillingOutboxEvent.PAYMENT_NOT_APPROVED_MAIL_REQUESTED)

    private fun rows(type: BillingOutboxEvent) = outbox.findAll().filter { it.eventType == type.name }

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))

    private companion object {
        val PAUSE_OVER: Duration = Duration.ofMinutes(2)
    }
}
