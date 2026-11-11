package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RetryBillingPaymentCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class RecoverBillingTickServiceIT(
    private val recoverBillingTickService: RecoverBillingTickService,
    private val runBillingTickService: RunBillingTickService,
    private val retryBillingPaymentService: RetryBillingPaymentService,
    private val getWorkspaceBillingService: GetWorkspaceBillingService,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @Test
    fun `응답을 잃은 승인은 UNKNOWN 동안 재결제·새 구매를 막고 복구 tick 이 조회로 승인을 반영한다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(team)
        val start = Instant.now()

        runBillingTickService(start)

        val unknown = onlyAttempt()
        assertThat(unknown.status).isEqualTo(AttemptStatus.UNKNOWN)
        val detail = requireNotNull(getWorkspaceBillingService(team.workspaceId, team.adminId).detail)
        assertThatThrownBy {
            retryBillingPaymentService(
                RetryBillingPaymentCommand(
                    team.workspaceId,
                    team.adminId,
                    unknown.cycleId,
                    "retry",
                    requireNotNull(unknown.id),
                    detail.subscriptionVersion,
                    requireNotNull(detail.methodVersion),
                ),
            )
        }.isInstanceOf(BillingInProgressException::class.java)
        assertThatThrownBy { scenario.create(team) }.isInstanceOf(BillingInProgressException::class.java)

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(pg.approvals).hasSize(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)
        assertThat(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).status)
            .isEqualTo(SubscriptionStatus.ACTIVE)
    }

    @Test
    fun `리스가 지나 둘째 작업자가 가져가도 승인 효과와 지급은 하나이고 늦게 돌아온 첫 작업자는 무효과다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.HOLD)
        scenario.completed(team)
        val start = Instant.now()

        val first = CompletableFuture.supplyAsync { runBillingTickService(start) }
        pg.awaitHeld()
        recoverBillingTickService(start + Duration.ofMinutes(3))

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)

        pg.release()
        first.get(20, TimeUnit.SECONDS)

        val settled = onlyAttempt()
        assertThat(settled.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(settled.requiresManualReview).isFalse()
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)
        assertThat(pg.approvals).hasSize(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
    }

    @Test
    fun `재전송 기한이 지난 결과 불명은 승인을 다시 보내지 않고 조회만 한다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        scenario.completed(team)
        val start = Instant.now()
        runBillingTickService(start)

        recoverBillingTickService(start + Duration.ofDays(15))

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(pg.findRequests.get()).isEqualTo(1)
    }

    @Test
    fun `PG 가 재전송을 보장하지 않으면 기한 안이어도 조회만 한다`() {
        val team = scenario.team()
        pg.retryWindow = null
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        scenario.completed(team)
        val start = Instant.now()
        runBillingTickService(start)

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(pg.findRequests.get()).isEqualTo(1)
    }

    @Test
    fun `기한 안의 결과 불명은 같은 orderId 와 같은 멱등키로 다시 보낸다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(team)
        val start = Instant.now()
        runBillingTickService(start)
        val before = onlyAttempt()
        // 조회가 승인을 못 보는 경우(PG 가 아직 못 봤다)를 만들려고 효과를 지운다
        pg.approvals.clear()

        recoverBillingTickService(start + Duration.ofMinutes(5))

        val after = onlyAttempt()
        assertThat(after.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(after.orderId).isEqualTo(before.orderId)
        assertThat(after.idempotencyKey).isEqualTo(before.idempotencyKey)
        assertThat(pg.chargeRequests.get()).isEqualTo(2)
        assertThat(count("billing_payment_attempts")).isEqualTo(1)
    }

    private fun onlyAttempt(): PaymentAttempt = requireNotNull(
        attempts.findById(
            jdbcTemplate.queryForList(
                "SELECT id FROM billing_payment_attempts",
                String::class.java,
            ).single().let(::requireNotNull),
        ),
    )

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))
}
