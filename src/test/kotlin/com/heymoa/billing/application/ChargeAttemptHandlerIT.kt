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

/**
 * 첫 구매의 결과 불명 승인을 망취소로 닫는다(APP-1600). 조회가 「없다」고 답하고 첫 전송 뒤 `billing.net-cancel-after`(90초) 이상
 * `billing.net-cancel-window`(1시간) 미만일 때만 부르고, 「없음」은 확정 거절, 「취소함·이미 취소」는 다시 조회한 취소된 승인으로 보상 환불,
 * 그 밖은 UNKNOWN 이다.
 */
class ChargeAttemptHandlerIT(
    private val runBillingTickService: RunBillingTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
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
    fun `첫 구매라도 첫 전송 90초 전의 못 찾음에는 망취소를 부르지 않는다`() {
        val (team, sent) = lostPurchase(Charge.UNKNOWN_NO_EFFECT)

        recoverBillingTickService(sent + Duration.ofSeconds(45))
        recoverBillingTickService(sent + Duration.ofSeconds(75))

        assertThat(pg.findRequests.get()).isEqualTo(2)
        assertThat(pg.netCancelRequests.get()).isZero()
        assertThat(onlyAttempt(team).status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(onlyAttempt(team).nextAttemptAt).isEqualTo(sent + Duration.ofSeconds(105))
    }

    @Test
    fun `90초 뒤 못 찾음이면 망취소를 한 번 부르고 없음이면 거절로 닫아 미승인 메일 하나와 다시 사기를 연다`() {
        val (team, sent) = lostPurchase(Charge.UNKNOWN_NO_EFFECT)
        recoverBillingTickService(sent + Duration.ofSeconds(45))
        recoverBillingTickService(sent + Duration.ofSeconds(75))

        LogCapture(ChargeAttemptHandler::class).use { log ->
            recoverBillingTickService(sent + Duration.ofSeconds(105))
            assertThat(log.lines("결제 망취소 응답 완료")).singleElement().asString()
                .contains("orderId=${onlyAttempt(team).orderId}", "result=NotFound")
        }

        val failed = onlyAttempt(team)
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

        // 같은 거절을 다시 반영해도 의도·사건이 늘지 않는다
        applyChargeResultHandler.apply(
            requireNotNull(failed.id),
            failed.claimGeneration,
            ChargeDeclined(ChargeAttemptHandler.NET_CANCEL_NOT_FOUND),
            Instant.now(),
        )
        recoverBillingTickService(sent + Duration.ofMinutes(5))
        assertThat(notApprovedRows()).hasSize(1)
        assertThat(events.events.filter { it.name == ProductEventName.BILLING_PAYMENT_DECLINED }).hasSize(1)
        assertThat(pg.netCancelRequests.get()).isEqualTo(1)

        // 닫혔으니 새 구매를 받는다(첫 승인의 결과 불명이 건 승인 전송 보류가 지난 뒤)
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
    fun `망취소 답을 모르면 UNKNOWN 으로 두고 다음 회차에 다시 부르며 1시간이 지나면 조회만 한다`() {
        val (team, sent) = lostPurchase(Charge.UNKNOWN_NO_EFFECT)
        pg.netCancelAnswer = NetCancelResult.Unknown(ProviderUnknownReason.TIMEOUT)

        recoverBillingTickService(sent + Duration.ofSeconds(105))
        assertThat(onlyAttempt(team).status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(onlyAttempt(team).errorCode).isEqualTo(ApplyChargeResultHandler.NOT_FOUND_CODE)
        assertThat(pg.netCancelRequests.get()).isEqualTo(1)

        recoverBillingTickService(sent + Duration.ofMinutes(3))
        assertThat(pg.netCancelRequests.get()).isEqualTo(2)

        // 망취소 유효 시간(1시간) 경계부터는 부르지 않고 조회만 이어 간다
        recoverBillingTickService(sent + Duration.ofHours(1))
        recoverBillingTickService(sent + Duration.ofHours(2))
        assertThat(pg.netCancelRequests.get()).isEqualTo(2)
        assertThat(pg.findRequests.get()).isEqualTo(4)
        assertThat(onlyAttempt(team).status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
    }

    @Test
    fun `조회가 우리 밖에서 이미 취소된 승인을 찾으면 망취소 없이 권한을 주지 않고 보상 환불로 간다`() {
        val (team, sent) = lostPurchase(Charge.LOSE_RESPONSE)
        val effect = pg.approvals.keys.single()
        pg.cancels[ScriptedBillingProvider.CancelEffect(effect.orderId, effect.amountKrw)] =
            CancelCompleted("tx-outside", Instant.now())

        recoverBillingTickService(sent + Duration.ofSeconds(45))
        // 보상 환불은 반영 시각에 실행 예정이고 실행 tick 이 보낸다
        runBillingTickService(sent + Duration.ofMinutes(2))

        assertThat(pg.netCancelRequests.get()).isZero()
        assertCompensated(team, "tx-outside")
    }

    private fun assertCanceledApprovalCompensated(answer: NetCancelResult?) {
        val (team, sent) = lostPurchase(Charge.LOSE_RESPONSE)
        // PG 에 승인이 있지만 조회는 세 번 다 못 본다
        pg.lookupVisible = false
        recoverBillingTickService(sent + Duration.ofSeconds(45))
        recoverBillingTickService(sent + Duration.ofSeconds(75))
        pg.netCancelAnswer = answer

        LogCapture(ChargeAttemptHandler::class).use { log ->
            recoverBillingTickService(sent + Duration.ofSeconds(105))
            assertThat(log.lines("결제 망취소 승인 발견")).singleElement().asString()
                .contains("result=${(answer ?: NetCancelResult.Canceled).javaClass.simpleName}")
        }
        // 보상 환불은 반영 시각에 실행 예정이고 실행 tick 이 보낸다
        runBillingTickService(sent + Duration.ofMinutes(2))

        assertThat(pg.netCancelRequests.get()).isEqualTo(1)
        assertCompensated(team, pg.cancels.values.single().transactionKey)
    }

    /** 권한·결제 완료 없이 보상 환불이 PG 의 취소를 조회로 확정해 끝났고 환불 완료 메일이 남았으며 새 구매를 받는다. */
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
        // PG 의 취소는 하나다 — 이미 취소된 결제를 다시 취소하지 않는다
        assertThat(pg.cancels).hasSize(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(attempts.existsUnsettledBySubscriptionId(attempt.subscriptionId)).isFalse()

        pg.nextCharge(Charge.APPROVE)
        scenario.completed(team)
        runBillingTickService(Instant.now() + PAUSE_OVER)
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.ACTIVE)
    }

    /** 첫 구매의 승인 응답을 잃었다. 공간과 첫 전송 시각을 돌려준다. */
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

    /** 그 공간의 첫 시도. */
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
        /** 결과 불명 한 번이 거는 승인 전송 보류(1분)보다 뒤. */
        val PAUSE_OVER: Duration = Duration.ofMinutes(2)
    }
}
