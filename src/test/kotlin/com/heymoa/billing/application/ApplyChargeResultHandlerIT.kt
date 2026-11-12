package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import com.heymoa.support.log.LogCapture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class ApplyChargeResultHandlerIT(
    private val applyChargeResultHandler: ApplyChargeResultHandler,
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val grants: EntitlementGrantRepository,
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

    /**
     * 같은 갱신 시도의 확정 거절이 두 경로(승인 응답과 복구 조회, 또는 두 worker)로 와서 root 잠금에 함께 줄 선다. 앞 결과가 회차를 닫고 구독을
     * 끝낸 뒤 뒤 결과는 이미 FAILED 인 시도를 보고 아무것도 하지 않는다 — 회차 닫힘·구독 종료·결과 대기 지급 회수·빌링키 삭제 의도가 한 번씩이다.
     */
    @Test
    fun `같은 시도의 확정 거절 두 건이 root 잠금에 줄 서도 회차 닫힘과 구독 종료는 한 번이다`() {
        val team = scenario.team(admins = 2)
        scenario.completed(team)
        runBillingTickService()
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        val subscriptionId = requireNotNull(root.id)
        val end = requireNotNull(root.currentPeriod).end
        runBillingRenewalTickService(end)
        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(subscriptionId))
        val attempt = attempts.findAllByCycleId(requireNotNull(renewal.id)).single()
        val declined = ChargeDeclined("REJECT_CARD_COMPANY")
        val now = end + Duration.ofSeconds(1)

        LogCapture(ApplyChargeResultHandler::class).use { results ->
            LogCapture(BillingKeyDeletionHandler::class).use { deletions ->
                val pending = transactionTemplate.execute {
                    jdbcTemplate.queryForList(
                        "SELECT id FROM billing_subscriptions WHERE id = ? FOR UPDATE",
                        subscriptionId,
                    )
                    val both = List(2) {
                        CompletableFuture.runAsync {
                            applyChargeResultHandler.apply(
                                requireNotNull(attempt.id),
                                attempt.claimGeneration,
                                declined,
                                now,
                            )
                        }
                    }
                    awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate), count = 2)
                    check(both.none { it.isDone }) { "거절 반영이 root 잠금 커밋 전에 끝났습니다." }
                    both
                }
                requireNotNull(pending).forEach { it.get(10, TimeUnit.SECONDS) }

                assertThat(results.lines("결제 거절 반영 완료")).hasSize(1)
                assertThat(results.lines("결제 거절 회차 종료 완료")).hasSize(1)
                assertThat(results.lines("결제 결과 모순 격리")).isEmpty()
                assertThat(deletions.lines("결제 빌링키 삭제 예약 완료")).hasSize(1)
            }
        }

        val failed = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(failed.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(failed.requiresManualReview).isFalse()
        assertThat(requireNotNull(cycles.findById(requireNotNull(renewal.id))).status).isEqualTo(CycleStatus.ABANDONED)
        val ended = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.UNPAID)
        assertThat(
            grants.findBySource(
                subscriptionId,
                GrantSourceKind.RENEWAL_PENDING,
                EntitlementGrant.renewalPendingSourceKey(renewal.id!!),
            )
                ?.status,
        ).isEqualTo(GrantStatus.REVOKED)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM billing_payment_methods WHERE subscription_id = ? AND key_deletion_requested_at IS NOT NULL",
                Int::class.java,
                subscriptionId,
            ),
        ).isEqualTo(1)
        // 종료 알림도 ADMIN 마다 한 건이다(APP-1560)
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT user_id FROM notifications WHERE type = 'SUBSCRIPTION_ENDED_UNPAID'",
                String::class.java,
            ),
        ).containsExactlyInAnyOrderElementsOf(team.adminIds)
    }

    @Test
    fun `승인 응답으로 확정된 결제는 PG 가 준 매출전표 주소를 남긴다`() {
        scenario.completed(scenario.team())

        runBillingTickService()

        val approval = pg.approvals.values.single()
        assertThat(approval.receiptUrl).isNotNull()
        assertThat(onlyAttempt().receiptUrl).isEqualTo(approval.receiptUrl)
    }

    @Test
    fun `응답을 잃고 조회로 확정된 결제도 같은 매출전표 주소를 남긴다`() {
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(scenario.team())
        val start = Instant.now()
        runBillingTickService(start)
        assertThat(onlyAttempt().receiptUrl).isNull()

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(onlyAttempt().status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(onlyAttempt().receiptUrl).isEqualTo(pg.approvals.values.single().receiptUrl)
    }

    @Test
    fun `주소 없이 확정된 결제는 뒤의 같은 승인이 주소를 채우고 이미 있는 주소는 덮지 않는다`() {
        val team = scenario.team()
        scenario.completed(team)
        runBillingTickService()
        val attempt = onlyAttempt()
        val id = requireNotNull(attempt.id)
        jdbcTemplate.update("UPDATE billing_payment_attempts SET receipt_url = NULL WHERE id = ?", id)
        val approval = ChargeApproved(
            requireNotNull(attempt.paymentKey),
            requireNotNull(attempt.approvedAt),
            attempt.amountKrw,
            "https://pg.test/receipts/first",
        )

        applyChargeResultHandler.apply(id, attempt.claimGeneration, approval, Instant.now())
        applyChargeResultHandler.apply(
            id,
            attempt.claimGeneration,
            approval.copy(receiptUrl = "https://pg.test/receipts/second"),
            Instant.now(),
        )

        assertThat(onlyAttempt().receiptUrl).isEqualTo("https://pg.test/receipts/first")
        assertThat(onlyAttempt().requiresManualReview).isFalse()
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)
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
