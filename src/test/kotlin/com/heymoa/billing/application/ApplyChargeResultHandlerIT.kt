package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class ApplyChargeResultHandlerIT(
    private val applyChargeResultHandler: ApplyChargeResultHandler,
    private val runBillingTickService: RunBillingTickService,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `root 잠금을 기다리기 전에 시도를 읽은 결과 불명 반영은 먼저 커밋된 승인과 지급을 덮지 않는다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.HOLD)
        scenario.completed(team)
        // 첫 작업자가 A1 을 집어 보낸 채 응답을 붙든다 — A1 은 PROCESSING·세대 1 이다
        val worker = CompletableFuture.supplyAsync { runBillingTickService() }
        pg.awaitHeld()
        val attempt = onlyAttempt()
        assertThat(attempt.status).isEqualTo(AttemptStatus.PROCESSING)
        val approval = pg.approvals.values.single()

        // 승인 결과 TX 가 root 를 쥔 동안, 결과 불명 TX 가 시도를 먼저 읽고 root 잠금에 줄을 선다
        val late = transactionTemplate.execute {
            jdbcTemplate.queryForList(
                "SELECT id FROM billing_subscriptions WHERE id = ? FOR UPDATE",
                attempt.subscriptionId,
            )
            val unknown = CompletableFuture.runAsync {
                applyChargeResultHandler.apply(
                    requireNotNull(attempt.id),
                    attempt.claimGeneration,
                    ChargeUnknown(ProviderUnknownReason.TIMEOUT),
                    Instant.now(),
                )
            }
            awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate))
            applyChargeResultHandler.apply(requireNotNull(attempt.id), attempt.claimGeneration, approval, Instant.now())
            unknown
        }
        requireNotNull(late).get(10, TimeUnit.SECONDS)
        pg.release()
        worker.get(20, TimeUnit.SECONDS)

        val settled = onlyAttempt()
        assertThat(settled.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(settled.paymentKey).isEqualTo(approval.paymentKey)
        assertThat(settled.requiresManualReview).isFalse()
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)
        // 유료는 녹음 무제한이라 지급의 제공량이 비어 있다
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM billing_entitlement_grants WHERE source_kind = 'PAID' AND recording_allowance_ms IS NULL",
                Int::class.java,
            ),
        ).isEqualTo(1)
        assertThat(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).status)
            .isEqualTo(SubscriptionStatus.ACTIVE)
    }

    private fun onlyAttempt() = requireNotNull(
        attempts.findById(
            requireNotNull(
                jdbcTemplate.queryForList("SELECT id FROM billing_payment_attempts", String::class.java).single(),
            ),
        ),
    )

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))
}
