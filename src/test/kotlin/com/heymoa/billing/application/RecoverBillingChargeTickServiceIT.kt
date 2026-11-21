package com.heymoa.billing.application

import ch.qos.logback.classic.Level
import com.heymoa.billing.application.dto.ChargeResolution
import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.application.dto.ResolveChargeAttemptCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingAnchor
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.Operators
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.EnforcedBillingWorkspaces.Companion.OTHER_WORKSPACE_ID
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.concurrent.onNewThread
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.log.LogCapture
import com.heymoa.support.metrics.MeterCapture
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class RecoverBillingChargeTickServiceIT(
    private val recoverBillingChargeTickService: RecoverBillingChargeTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val runBillingTickService: RunBillingTickService,
    private val runBillingWatchTickService: RunBillingWatchTickService,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val enforced: EnforcedBillingWorkspaces,
    private val requestOperatorRefund: RequestOperatorRefundService,
    private val operators: Operators,
    private val resolveChargeAttemptService: ResolveChargeAttemptService,
    private val fixtures: Fixtures,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `응답을 잃은 승인은 UNKNOWN 동안 새 구매를 막고 복구 tick 이 조회로 승인을 반영한다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(team)
        val start = Instant.now()

        runBillingTickService(start)

        val unknown = onlyAttempt()
        assertThat(unknown.status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThatThrownBy { scenario.create(team) }.isInstanceOf(BillingInProgressException::class.java)

        recoverBillingChargeTickService(start + Duration.ofMinutes(5))

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(onlyAttempt().errorCode).isNull()
        assertThat(pg.approvals).hasSize(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)
        assertThat(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).status)
            .isEqualTo(SubscriptionStatus.ACTIVE)
    }

    @Test
    fun `자정 직전에 보낸 승인이 다음 날 승인되면 조회가 다음 날짜로 찾고 환불도 그 승인 날짜로 취소한다`() {
        val team = scenario.team()
        val midnight = LocalDate.now(BillingAnchor.SEOUL).plusDays(1).atStartOfDay(BillingAnchor.SEOUL).toInstant()
        val sentAt = midnight - Duration.ofSeconds(1)
        val approvedAt = midnight + Duration.ofSeconds(1)
        pg.clock = Clock.fixed(approvedAt, ZoneOffset.UTC)
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(team)

        runBillingTickService(sentAt)
        recoverBillingChargeTickService(sentAt + Duration.ofMinutes(5))

        val settled = onlyAttempt()
        assertThat(settled.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(settled.approvedAt).isEqualTo(approvedAt)
        assertThat(pg.sentFinds.map { it.dispatchedAt.atZone(BillingAnchor.SEOUL).toLocalDate() })
            .containsOnly(sentAt.atZone(BillingAnchor.SEOUL).toLocalDate())

        operators.allow(team.adminId)
        requestOperatorRefund(
            RequestOperatorRefundCommand(team.adminId, requireNotNull(settled.id), "문의 환불", "refund-1"),
        )
        runBillingTickService(Instant.now() + Duration.ofSeconds(1))

        assertThat(pg.sentCancels.single().approvedAt).isEqualTo(approvedAt)
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM billing_refunds", String::class.java))
            .isEqualTo(RefundStatus.SUCCEEDED.name)
        assertThat(pg.cancels).hasSize(1)
    }

    @Test
    fun `복구 한도로 수동 확인이 선 결과 불명도 조회가 승인을 확정하면 수동 확인을 내린다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(team)
        val start = Instant.now()
        runBillingTickService(start)
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET requires_manual_review = true WHERE id = ?",
            onlyAttempt().id,
        )

        recoverBillingChargeTickService(start + Duration.ofMinutes(5))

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

        val first = onNewThread { runBillingTickService(start) }
        pg.awaitHeld()
        recoverBillingChargeTickService(start + Duration.ofMinutes(3))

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
        pg.approvals[ScriptedBillingProvider.Effect(unknown.orderId, unknown.amountKrw)] =
            ChargeApproved("pay-mismatch", start, unknown.amountKrw + 1)

        recoverBillingChargeTickService(start + Duration.ofMinutes(5))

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
    fun `결과 불명은 복구를 거듭해 조회가 못 찾음이어도 승인을 다시 보내지 않고 조회에 첫 전송 시각을 싣는다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        scenario.completed(team)
        val start = Instant.now()
        runBillingTickService(start)
        pg.netCancelAnswer = NetCancelResult.Unknown(ProviderUnknownReason.TIMEOUT)
        val dispatchedAt = requireNotNull(onlyAttempt().firstDispatchedAt)

        listOf(5L, 20L, 60L).forEach {
            recoverBillingChargeTickService(dispatchedAt + Duration.ofMinutes(it))
            runBillingWatchTickService(dispatchedAt + Duration.ofMinutes(it))
        }

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(onlyAttempt().requiresManualReview).isTrue()
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(pg.findRequests.get()).isEqualTo(3)
        assertThat(pg.sentFinds.map { it.orderId to it.dispatchedAt }.distinct())
            .containsExactly(onlyAttempt().orderId to dispatchedAt)
        assertThat(count("billing_payment_attempts")).isEqualTo(1)
    }

    @Test
    fun `조회가 없다고 답하면 PG_NOT_FOUND 를, 물어보지 못하면 PG_RESULT_UNKNOWN 을 시도에 남기고 결과 불명 WARN 과 지표는 처음 한 번이다`() {
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        scenario.completed(scenario.team())
        val start = Instant.now()
        pg.netCancelAnswer = NetCancelResult.Unknown(ProviderUnknownReason.TIMEOUT)

        MeterCapture().use { meters ->
            LogCapture(ApplyChargeResultHandler::class).use { log ->
                runBillingTickService(start)
                assertThat(onlyAttempt().errorCode).isEqualTo(ApplyChargeResultHandler.UNKNOWN_CODE)

                recoverBillingChargeTickService(start + Duration.ofMinutes(2))
                assertThat(onlyAttempt().errorCode).isEqualTo(ApplyChargeResultHandler.NOT_FOUND_CODE)

                pg.lookupFails = true
                recoverBillingChargeTickService(start + Duration.ofMinutes(4))
                assertThat(onlyAttempt().errorCode).isEqualTo(ApplyChargeResultHandler.UNKNOWN_CODE)

                assertThat(log.lines("결제 승인 결과 불명").map { it.substringAfter("reason=") })
                    .containsExactly(ApplyChargeResultHandler.UNKNOWN_CODE)
            }
            assertThat(meters.counter(BillingMetrics.CHARGE_RESULTS, "outcome", BillingMetrics.UNKNOWN)).isEqualTo(1.0)
        }
        assertThat(pg.findRequests.get()).isEqualTo(2)
        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.UNKNOWN)
    }

    @Test
    fun `결과 불명 직후 곧바로 조회하고 PG 가 없다고 하면 첫 전송 뒤 5초 간격으로 보되 지난 시각은 몰아서 보지 않는다`() {
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        scenario.completed(scenario.team())
        runBillingTickService(Instant.now())
        val sent = requireNotNull(onlyAttempt().firstDispatchedAt)
        assertThat(onlyAttempt().nextAttemptAt).isBetween(sent, sent + Duration.ofSeconds(1))

        recoverBillingChargeTickService(sent + Duration.ofSeconds(1))
        assertThat(pg.findRequests.get()).isEqualTo(1)
        assertThat(onlyAttempt().nextAttemptAt).isEqualTo(sent + Duration.ofSeconds(5))

        recoverBillingChargeTickService(sent + Duration.ofSeconds(4))
        assertThat(pg.findRequests.get()).isEqualTo(1)

        recoverBillingChargeTickService(sent + Duration.ofSeconds(47))
        assertThat(pg.findRequests.get()).isEqualTo(2)
        assertThat(onlyAttempt().nextAttemptAt).isEqualTo(sent + Duration.ofSeconds(50))
        assertThat(pg.netCancelRequests.get()).isZero()
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
    }

    @Test
    fun `30초 복구 tick 은 승인 시도를 집지 않는다`() {
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(scenario.team())
        val start = Instant.now()
        runBillingTickService(start)

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(pg.findRequests.get()).isZero()
        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(onlyAttempt().claimGeneration).isEqualTo(1)
    }

    @Test
    fun `첫 전송 1시간이 지나도 확정되지 않으면 자동 조회를 멈추고 수동 확인으로 두며 운영자 확정으로 닫힌다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        scenario.completed(team)
        runBillingTickService(Instant.now())
        val sent = requireNotNull(onlyAttempt().firstDispatchedAt)
        pg.netCancelAnswer = NetCancelResult.Unknown(ProviderUnknownReason.TIMEOUT)
        recoverBillingChargeTickService(sent + Duration.ofMinutes(5))

        LogCapture(ApplyChargeResultHandler::class).use { log ->
            recoverBillingChargeTickService(sent + Duration.ofHours(1))
            recoverBillingChargeTickService(sent + Duration.ofHours(2))
            recoverBillingChargeTickService(sent + Duration.ofDays(1))

            assertThat(log.lines("결제 승인 자동 확인 종료", Level.WARN)).singleElement().asString()
                .contains("attemptId=${onlyAttempt().id}", "reason=${ApplyChargeResultHandler.NOT_FOUND_CODE}")
            assertThat(log.lines("결제 승인 결과 불명")).isEmpty()
        }
        val stopped = onlyAttempt()
        assertThat(stopped.status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(stopped.nextAttemptAt).isNull()
        assertThat(stopped.requiresManualReview).isTrue()
        assertThat(pg.findRequests.get()).isEqualTo(2)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)

        resolveChargeAttemptService(
            ResolveChargeAttemptCommand(
                requireNotNull(fixtures.user().id).also(operators::allow),
                requireNotNull(stopped.id),
                ChargeResolution.NOT_APPROVED,
                null,
                "관리자 화면에서 승인 없음 확인",
                "resolve-stopped",
            ),
        )
        val closed = onlyAttempt()
        assertThat(closed.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(closed.requiresManualReview).isFalse()
        assertThat(attempts.existsUnsettledBySubscriptionId(closed.subscriptionId)).isFalse()
    }

    @Test
    fun `결과 불명 승인은 백 번을 집어도 첫 전송 10분 전에는 수동 확인이 없고 10분에 감시가 세우며 다음 조회는 첫 전송 기준이다`() {
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        scenario.completed(scenario.team())
        runBillingTickService(Instant.now())
        val sent = requireNotNull(onlyAttempt().firstDispatchedAt)
        jdbcTemplate.update("UPDATE billing_payment_attempts SET claim_generation = 100")
        pg.netCancelAnswer = NetCancelResult.Unknown(ProviderUnknownReason.TIMEOUT)

        recoverBillingChargeTickService(sent + Duration.ofMinutes(5))

        val recovered = onlyAttempt()
        assertThat(recovered.claimGeneration).isEqualTo(101)
        assertThat(recovered.requiresManualReview).isFalse()
        assertThat(recovered.nextAttemptAt).isEqualTo(sent + Duration.ofMinutes(6))

        runBillingWatchTickService(sent + Duration.ofMinutes(10) - Duration.ofSeconds(1))
        assertThat(onlyAttempt().requiresManualReview).isFalse()

        LogCapture(WatchBillingHandler::class).use { log ->
            runBillingWatchTickService(sent + Duration.ofMinutes(10))
            runBillingWatchTickService(sent + Duration.ofMinutes(11))

            assertThat(onlyAttempt().requiresManualReview).isTrue()
            assertThat(log.lines("결제 승인 결과 불명", Level.WARN)).singleElement().asString()
                .contains(
                    "attemptId=${recovered.id}",
                    "manualReview=true",
                    "reason=${ApplyChargeResultHandler.NOT_FOUND_CODE}",
                )
        }
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
    }

    @Test
    fun `조회가 한 번도 돌지 못해도 감시가 10분에 수동 확인을 세우고 늦게 보인 승인이 확정되면 풀린다`() {
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(scenario.team())
        runBillingTickService(Instant.now())
        val sent = requireNotNull(onlyAttempt().firstDispatchedAt)

        runBillingWatchTickService(sent + Duration.ofMinutes(10))

        assertThat(pg.findRequests.get()).isZero()
        assertThat(onlyAttempt().requiresManualReview).isTrue()

        recoverBillingChargeTickService(sent + Duration.ofMinutes(11))

        val settled = onlyAttempt()
        assertThat(settled.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(settled.requiresManualReview).isFalse()
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
    }

    @Test
    fun `조회에 아직 안 보이는 승인은 다시 보내지 않고 UNKNOWN 으로 두었다가 보이면 확정한다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(team)
        val start = Instant.now()
        runBillingTickService(start)
        pg.lookupVisible = false

        recoverBillingChargeTickService(start + Duration.ofSeconds(45))

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)

        pg.lookupVisible = true
        recoverBillingChargeTickService(start + Duration.ofMinutes(20))

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(pg.sentCharges).hasSize(1)
        assertThat(pg.approvals).hasSize(1)
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)
    }

    @Test
    fun `보내지 못한 승인은 전송 기록 없이 PENDING 으로 돌아가 다음 실행 tick 이 같은 시도로 한 번 승인한다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.NOT_SENT)
        scenario.completed(team)
        val start = Instant.now()

        runBillingTickService(start)

        val returned = onlyAttempt()
        assertThat(returned.status).isEqualTo(AttemptStatus.PENDING)
        assertThat(returned.firstDispatchedAt).isNull()
        assertThat(pg.approvals).isEmpty()

        runBillingTickService(start + Duration.ofSeconds(2))

        val settled = onlyAttempt()
        assertThat(settled.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(settled.id).isEqualTo(returned.id)
        assertThat(pg.sentCharges.map { it.orderId }).containsExactly(returned.orderId, returned.orderId)
        assertThat(pg.approvals).hasSize(1)
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)
        assertThat(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).status)
            .isEqualTo(SubscriptionStatus.ACTIVE)
    }

    @Test
    fun `빌링키를 풀지 못하면 승인을 보내지 않고 전송 기록도 남기지 않아 리스 뒤 복구가 다시 전송을 시도한다`() {
        val team = scenario.team()
        scenario.completed(team)
        val original = jdbcTemplate.queryForObject(
            "SELECT billing_key_ciphertext FROM billing_payment_methods",
            ByteArray::class.java,
        )
        jdbcTemplate.update("UPDATE billing_payment_methods SET billing_key_ciphertext = ?", byteArrayOf(1, 2, 3))
        val start = Instant.now()

        runBillingTickService(start)

        val claimed = onlyAttempt()
        assertThat(pg.chargeRequests.get()).isZero()
        assertThat(claimed.status).isEqualTo(AttemptStatus.PROCESSING)
        assertThat(claimed.firstDispatchedAt).isNull()

        recoverBillingChargeTickService(start + Duration.ofMinutes(3))

        val retried = onlyAttempt()
        assertThat(retried.claimGeneration).isEqualTo(claimed.claimGeneration + 1)
        assertThat(retried.firstDispatchedAt).isNull()
        assertThat(pg.chargeRequests.get()).isZero()
        assertThat(pg.findRequests.get()).isZero()

        jdbcTemplate.update("UPDATE billing_payment_methods SET billing_key_ciphertext = ?", original)
        recoverBillingChargeTickService(start + Duration.ofMinutes(6))

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(pg.findRequests.get()).isZero()
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)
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

        recoverBillingChargeTickService(start + Duration.ofMinutes(5))

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)
    }

    @Test
    fun `집행 목록을 통째로 비워도 이미 보낸 승인은 조회로 확정한다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(team)
        val start = Instant.now()
        runBillingTickService(start)
        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.UNKNOWN)
        val saved = enforced.ids.toSet()
        enforced.ids.clear()
        try {
            recoverBillingChargeTickService(start + Duration.ofMinutes(5))
        } finally {
            enforced.ids += saved
        }

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)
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
