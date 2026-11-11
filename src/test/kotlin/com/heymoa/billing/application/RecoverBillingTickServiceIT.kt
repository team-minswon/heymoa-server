package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RetryBillingPaymentCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.EnforcedBillingWorkspaces.Companion.OTHER_WORKSPACE_ID
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.billing.SteppedClock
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

class RecoverBillingTickServiceIT(
    private val recoverBillingTickService: RecoverBillingTickService,
    private val runBillingTickService: RunBillingTickService,
    private val retryBillingPaymentService: RetryBillingPaymentService,
    private val getWorkspaceBillingService: GetWorkspaceBillingService,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val enforced: EnforcedBillingWorkspaces,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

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
        // 화면은 errorCode 를 확정 거절 코드로 읽는다. 결과 불명 때의 코드가 성공에 남으면 안 된다
        assertThat(onlyAttempt().errorCode).isNull()
        assertThat(pg.approvals).hasSize(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)
        assertThat(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).status)
            .isEqualTo(SubscriptionStatus.ACTIVE)
    }

    @Test
    fun `복구 한도로 수동 확인이 선 결과 불명도 조회가 승인을 확정하면 수동 확인을 내린다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(team)
        val start = Instant.now()
        runBillingTickService(start)
        // recovery-claim-limit 번 조회하고도 몰라 수동 확인을 세운 상태
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET requires_manual_review = true WHERE id = ?",
            onlyAttempt().id,
        )

        recoverBillingTickService(start + Duration.ofMinutes(5))

        val settled = onlyAttempt()
        assertThat(settled.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(settled.requiresManualReview).isFalse()
        assertThat(attempts.existsUnsettledBySubscriptionId(settled.subscriptionId)).isFalse()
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
    fun `조회로 확정된 승인의 금액이 원 시도와 다르면 권한을 주지 않고 금액 모순으로 격리한다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        scenario.completed(team)
        val start = Instant.now()
        runBillingTickService(start)
        val unknown = onlyAttempt()
        // 어댑터의 조회는 금액을 모른 채 PG 장부의 승인을 그대로 돌려준다
        pg.approvals[ScriptedBillingProvider.Effect(unknown.orderId, unknown.idempotencyKey, unknown.amountKrw)] =
            ChargeApproved("pay-mismatch", start, unknown.amountKrw + 1)

        recoverBillingTickService(start + Duration.ofMinutes(5))

        val settled = onlyAttempt()
        assertThat(pg.findRequests.get()).isEqualTo(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(settled.requiresManualReview).isTrue()
        assertThat(settled.errorCode).isEqualTo("AMOUNT_MISMATCH")
        assertThat(count("billing_entitlement_grants")).isEqualTo(0)
        assertThat(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).status)
            .isNotEqualTo(SubscriptionStatus.ACTIVE)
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
    fun `기한 안의 결과 불명은 같은 orderId 와 같은 멱등키로 다시 보낸다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(team)
        val start = Instant.now()
        runBillingTickService(start)
        // 승인 효과는 PG 에 있지만 조회에는 아직 안 보인다
        pg.lookupVisible = false

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.SUCCEEDED)
        // DB 에 남은 키가 아니라 실제로 보낸 두 요청이 같은 주문·같은 키·같은 금액인지 본다
        assertThat(pg.sentCharges).hasSize(2)
        assertThat(pg.sentCharges.map { Triple(it.orderId, it.idempotencyKey, it.amountKrw) }.distinct()).hasSize(1)
        assertThat(pg.approvals).hasSize(1)
        assertThat(count("billing_payment_attempts")).isEqualTo(1)
    }

    @Test
    fun `집행 목록에서 빠진 공간이라도 이미 보낸 승인은 조회로 확정한다`() {
        val team = scenario.team()
        enforced.enforce(OTHER_WORKSPACE_ID)
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(team)
        val start = Instant.now()
        runBillingTickService(start)
        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.UNKNOWN)
        enforced.release(team.workspaceId)

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)
    }

    @Test
    fun `집행 목록에서 빠진 공간이라도 조회 NotFound 면 기한 안에서 같은 키로 다시 보내 확정한다`() {
        val team = scenario.team()
        enforced.enforce(OTHER_WORKSPACE_ID)
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(team)
        val start = Instant.now()
        runBillingTickService(start)
        pg.lookupVisible = false
        enforced.release(team.workspaceId)

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(pg.sentCharges.map { Triple(it.orderId, it.idempotencyKey, it.amountKrw) }.distinct()).hasSize(1)
        assertThat(pg.sentCharges).hasSize(2)
        assertThat(pg.approvals).hasSize(1)
    }

    @Test
    fun `조회하는 사이 재전송 기한이 지나면 tick 시작 시각이 기한 안이었어도 승인을 다시 보내지 않는다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        scenario.completed(team)
        val start = Instant.now()
        runBillingTickService(start)
        val deadline = requireNotNull(onlyAttempt().mutationRetryDeadline)
        val clock = SteppedClock(deadline - Duration.ofSeconds(1))
        // 조회가 오래 걸려 돌아왔을 때는 이미 기한이 지났다
        pg.onFindCharge = { clock.now = deadline + Duration.ofSeconds(1) }

        recoverBillingTickService(clock)

        assertThat(pg.findRequests.get()).isEqualTo(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.UNKNOWN)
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
