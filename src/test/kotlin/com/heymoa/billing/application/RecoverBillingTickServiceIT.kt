package com.heymoa.billing.application

import ch.qos.logback.classic.Level
import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingAnchor
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingOperators
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.EnforcedBillingWorkspaces.Companion.OTHER_WORKSPACE_ID
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.log.LogCapture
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

class RecoverBillingTickServiceIT(
    private val recoverBillingTickService: RecoverBillingTickService,
    private val runBillingTickService: RunBillingTickService,
    private val runBillingWatchTickService: RunBillingWatchTickService,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val enforced: EnforcedBillingWorkspaces,
    private val requestOperatorRefund: RequestOperatorRefundService,
    private val operators: BillingOperators,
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

    /**
     * V04 27번. 자정(BillingAnchor.SEOUL) 직전에 보낸 승인이 PG 에서 자정을 넘겨 승인되고 응답을 잃었다. 조회는 전송 날짜와 그 다음 날을 보고 찾고, PG 가
     * 알려 준 승인 시각(다음 날)을 남긴다. 뒤의 전액 취소는 그 승인 날짜로 원 거래를 찾아야 끝난다 — 전송 날짜로 찾으면 PG 가 거래를 모른다.
     */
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
        recoverBillingTickService(sentAt + Duration.ofMinutes(5))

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
        pg.approvals[ScriptedBillingProvider.Effect(unknown.orderId, unknown.amountKrw)] =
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
    fun `결과 불명은 복구를 거듭해 조회가 못 찾음이어도 승인을 다시 보내지 않고 조회에 첫 전송 시각을 싣는다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        scenario.completed(team)
        val start = Instant.now()
        runBillingTickService(start)
        // 첫 구매라 90초 뒤 못 찾음에는 망취소가 가는데, 그 답을 못 받아 결과 불명으로 남는다(망취소는 ChargeAttemptHandlerIT)
        pg.netCancelAnswer = NetCancelResult.Unknown(ProviderUnknownReason.TIMEOUT)
        val dispatchedAt = requireNotNull(onlyAttempt().firstDispatchedAt)

        listOf(5L, 20L, 60L).forEach {
            recoverBillingTickService(start + Duration.ofMinutes(it))
            runBillingWatchTickService(start + Duration.ofMinutes(it))
        }

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.UNKNOWN)
        // 10분·30분이 지나 수동 확인이 서도 승인은 다시 보내지 않는다
        assertThat(onlyAttempt().requiresManualReview).isTrue()
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(pg.findRequests.get()).isEqualTo(3)
        assertThat(pg.sentFinds.map { it.orderId to it.dispatchedAt }.distinct())
            .containsExactly(onlyAttempt().orderId to dispatchedAt)
        assertThat(count("billing_payment_attempts")).isEqualTo(1)
    }

    @Test
    fun `조회가 없다고 답하면 PG_NOT_FOUND 를, 물어보지 못하면 PG_RESULT_UNKNOWN 을 시도와 WARN 에 남긴다`() {
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        scenario.completed(scenario.team())
        val start = Instant.now()
        runBillingTickService(start)
        // 첫 구매라 90초 뒤 못 찾음에는 망취소가 가는데, 그 답을 못 받아 결과 불명으로 남는다(망취소는 ChargeAttemptHandlerIT)
        pg.netCancelAnswer = NetCancelResult.Unknown(ProviderUnknownReason.TIMEOUT)
        // 승인 응답 자체를 못 받았다
        assertThat(onlyAttempt().errorCode).isEqualTo(ApplyChargeResultHandler.UNKNOWN_CODE)

        LogCapture(ApplyChargeResultHandler::class).use { log ->
            recoverBillingTickService(start + Duration.ofMinutes(2))
            assertThat(onlyAttempt().errorCode).isEqualTo(ApplyChargeResultHandler.NOT_FOUND_CODE)

            pg.lookupFails = true
            recoverBillingTickService(start + Duration.ofMinutes(4))
            assertThat(onlyAttempt().errorCode).isEqualTo(ApplyChargeResultHandler.UNKNOWN_CODE)

            assertThat(log.lines("결제 승인 결과 불명").map { it.substringAfter("reason=") })
                .containsExactly(ApplyChargeResultHandler.NOT_FOUND_CODE, ApplyChargeResultHandler.UNKNOWN_CODE)
        }
        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.UNKNOWN)
    }

    @Test
    fun `결과 불명 승인은 백 번을 집어도 첫 전송 10분 전에는 수동 확인이 없고 10분에 감시가 세우며 다음 조회는 첫 전송 기준이다`() {
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        scenario.completed(scenario.team())
        runBillingTickService(Instant.now())
        val sent = requireNotNull(onlyAttempt().firstDispatchedAt)
        jdbcTemplate.update("UPDATE billing_payment_attempts SET claim_generation = 100")
        // 첫 구매라 90초 뒤 못 찾음에는 망취소가 가는데, 그 답을 못 받아 결과 불명으로 남는다(망취소는 ChargeAttemptHandlerIT)
        pg.netCancelAnswer = NetCancelResult.Unknown(ProviderUnknownReason.TIMEOUT)

        recoverBillingTickService(sent + Duration.ofMinutes(5))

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
            // 한 번 세운 것은 다시 알리지 않는다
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

        // 복구 tick 이 PG·DB 를 기다리며 멈춘 동안에도 감시는 따로 돈다
        runBillingWatchTickService(sent + Duration.ofMinutes(10))

        assertThat(pg.findRequests.get()).isZero()
        assertThat(onlyAttempt().requiresManualReview).isTrue()

        recoverBillingTickService(sent + Duration.ofMinutes(11))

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
        // 승인 효과는 PG 에 있지만 조회에는 아직 안 보인다. 망취소를 부르기 전(첫 전송 90초 전)의 조회다
        pg.lookupVisible = false

        recoverBillingTickService(start + Duration.ofSeconds(75))

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)

        pg.lookupVisible = true
        recoverBillingTickService(start + Duration.ofMinutes(20))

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

        // 리스가 지나 복구가 집어도 전송 기록이 없으니 조회가 아니라 전송을 다시 시도한다(아직 못 풀어 또 보내지 않는다)
        recoverBillingTickService(start + Duration.ofMinutes(3))

        val retried = onlyAttempt()
        assertThat(retried.claimGeneration).isEqualTo(claimed.claimGeneration + 1)
        assertThat(retried.firstDispatchedAt).isNull()
        assertThat(pg.chargeRequests.get()).isZero()
        assertThat(pg.findRequests.get()).isZero()

        jdbcTemplate.update("UPDATE billing_payment_methods SET billing_key_ciphertext = ?", original)
        recoverBillingTickService(start + Duration.ofMinutes(6))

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

        recoverBillingTickService(start + Duration.ofMinutes(5))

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
            recoverBillingTickService(start + Duration.ofMinutes(5))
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
