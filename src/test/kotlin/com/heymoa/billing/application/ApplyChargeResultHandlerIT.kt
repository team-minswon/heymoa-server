package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.CancelEffect
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.billing.ScriptedTransactionSource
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
    private val refunds: RefundRepository,
    private val collectTransactions: CollectTransactionsService,
    private val runTransactionCollectionTickService: RunTransactionCollectionTickService,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val source: ScriptedTransactionSource,
    private val jdbcTemplate: JdbcTemplate,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() {
        pg.reset()
        source.reset()
    }

    @AfterEach
    fun verifyPg() {
        pg.verifyNoCallInTransaction()
        source.verifyNoCallInTransaction()
    }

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
     * 같은 갱신 시도의 확정 거절이 두 경로(승인 응답과 복구 조회, 또는 두 worker)로 와서 root 잠금에 함께 줄 선다. 앞 결과가 구독을 미납 유예로
     * 둔 뒤 뒤 결과는 이미 FAILED 인 시도를 보고 아무것도 하지 않는다 — 미납 전이·빌링키 삭제 의도·미납 알림이 한 번씩이다(APP-1623).
     */
    @Test
    fun `같은 시도의 확정 거절 두 건이 root 잠금에 줄 서도 미납 전이와 알림은 한 번이다`() {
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
                assertThat(results.lines("결제 거절 회차 반영 완료")).hasSize(1)
                assertThat(results.lines("결제 결과 모순 격리")).isEmpty()
                assertThat(deletions.lines("결제 빌링키 삭제 예약 완료")).hasSize(1)
            }
        }

        val failed = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(failed.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(failed.requiresManualReview).isFalse()
        // 미납 유예 동안 갱신 cycle 은 열려 있고 결과 대기 지급이 Pro 를 잇는다
        assertThat(requireNotNull(cycles.findById(requireNotNull(renewal.id))).status).isEqualTo(CycleStatus.OPEN)
        val pastDue = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(pastDue.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(pastDue.pastDueEndsAt).isEqualTo(now + Duration.ofDays(3))
        assertThat(
            grants.findBySource(
                subscriptionId,
                GrantSourceKind.RENEWAL_PENDING,
                EntitlementGrant.renewalPendingSourceKey(renewal.id!!),
            )
                ?.status,
        ).isEqualTo(GrantStatus.ACTIVE)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM billing_payment_methods WHERE subscription_id = ? AND key_deletion_requested_at IS NOT NULL",
                Int::class.java,
                subscriptionId,
            ),
        ).isEqualTo(1)
        // 미납 알림도 ADMIN 마다 한 건이다(APP-1623)
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT user_id FROM notifications WHERE type = 'SUBSCRIPTION_PAYMENT_DECLINED'",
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

    @Test
    fun `이미 승인된 결제에 같은 결제 키·다른 금액의 승인이 오면 영수증 주소를 채우지 않고 수동 확인을 세운다`() {
        val team = scenario.team()
        scenario.completed(team)
        runBillingTickService()
        val attempt = onlyAttempt()
        val id = requireNotNull(attempt.id)
        jdbcTemplate.update("UPDATE billing_payment_attempts SET receipt_url = NULL WHERE id = ?", id)
        val approval = ChargeApproved(
            requireNotNull(attempt.paymentKey),
            requireNotNull(attempt.approvedAt),
            attempt.amountKrw + 1,
            "https://pg.test/receipts/mismatch",
        )

        applyChargeResultHandler.apply(id, attempt.claimGeneration, approval, Instant.now())

        val flagged = onlyAttempt()
        assertThat(flagged.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(flagged.requiresManualReview).isTrue()
        assertThat(flagged.errorCode).isEqualTo("AMOUNT_MISMATCH")
        assertThat(flagged.receiptUrl).isNull()
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)
    }

    /**
     * 갱신 승인의 응답을 잃은 사이 상점 화면에서 지금 기간 결제를 전액 취소했고, 거래 대사가 그 취소로 구독을 끝내며 열린 갱신 회차를 닫았다
     * (`ApplyRefundResultHandler.settleMoney`). 뒤에 조회가 갱신 승인을 확정하면 닫힌 회차라 권한 대신 보상 환불로 돌려준다.
     */
    @Test
    fun `닫힌 갱신 회차에 늦게 확정된 승인은 권한을 주지 않고 보상 환불로 돌려준다`() {
        val team = scenario.team()
        scenario.completed(team)
        runBillingTickService()
        val first = onlyAttempt()
        val end = requireNotNull(rootOf(team).currentPeriod).end
        runBillingRenewalTickService(end)
        pg.nextCharge(Charge.LOSE_RESPONSE)
        // 갱신 승인은 PG 에서도 기간 끝에 일어난다 — 조회가 그 날짜로 찾는다
        pg.clock = shiftedTo(end + Duration.ofSeconds(1))
        runBillingTickService(end + Duration.ofSeconds(1))
        val renewal = renewalAttempt(first)
        assertThat(renewal.status).isEqualTo(AttemptStatus.UNKNOWN)
        pg.cancels[CancelEffect(first.orderId, first.amountKrw)] = CancelCompleted("tx-ext-1", Instant.now())
        source.add("t1", recent(), "DONE", first.amountKrw, first.paymentKey, first.orderId)
        source.add(
            "tx-ext-1",
            recent() + Duration.ofMinutes(1),
            "CANCELED",
            first.amountKrw,
            first.paymentKey,
            first.orderId,
        )
        collectTransactions()
        runTransactionCollectionTickService()
        assertThat(requireNotNull(cycles.findById(renewal.cycleId)).status).isEqualTo(CycleStatus.ABANDONED)

        val later = end + Duration.ofHours(1)
        LogCapture(ApplyChargeResultHandler::class).use { results ->
            recoverBillingTickService(later)
            assertThat(results.lines("결제 승인 권한 반영 보류")).singleElement().asString()
                .contains("reason=cycle_closed")
        }
        runBillingTickService(later + Duration.ofMinutes(1))

        assertCompensated(renewal)
        assertThat(requireNotNull(cycles.findById(renewal.cycleId)).status).isEqualTo(CycleStatus.ABANDONED)
        val root = rootOf(team)
        assertThat(root.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(root.closedReason).isEqualTo(SubscriptionClosedReason.REFUNDED)
    }

    @Test
    fun `갱신 승인이 왔을 때 구독 기간이 이미 옮겨졌으면 권한을 주지 않고 보상 환불로 돌려준다`() {
        val team = scenario.team()
        scenario.completed(team)
        runBillingTickService()
        val first = onlyAttempt()
        val end = requireNotNull(rootOf(team).currentPeriod).end
        runBillingRenewalTickService(end)
        pg.nextCharge(Charge.HOLD)
        val tick = CompletableFuture.supplyAsync { runBillingTickService(end + Duration.ofSeconds(1)) }
        pg.awaitHeld()
        // 정상 경로로는 닿지 않는다 — 기간은 그 열린 갱신 회차의 승인만 옮기고, 구독을 끝내는 길은 열린 회차를 같이 닫는다.
        // 방어 분기(period_moved)를 지나게 하려고 응답을 붙든 사이 지금 기간을 하루 늘려 둔다
        jdbcTemplate.update(
            "UPDATE billing_subscriptions SET current_period_end = current_period_end + interval '1 day' WHERE id = ?",
            first.subscriptionId,
        )
        val moved = requireNotNull(rootOf(team).currentPeriod)
        LogCapture(ApplyChargeResultHandler::class).use { results ->
            pg.release()
            tick.get(20, TimeUnit.SECONDS)
            assertThat(results.lines("결제 승인 권한 반영 보류")).singleElement().asString()
                .contains("reason=period_moved")
        }

        val renewal = renewalAttempt(first)
        assertCompensated(renewal)
        assertThat(requireNotNull(cycles.findById(renewal.cycleId)).status).isEqualTo(CycleStatus.REFUNDED)
        val root = rootOf(team)
        assertThat(root.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(root.currentPeriod).isEqualTo(moved)
        assertThat(root.currentPaidCycleId).isEqualTo(first.cycleId)
    }

    @Test
    fun `이미 유료인 구독에 구매 승인이 또 오면 권한을 주지 않고 보상 환불로 돌려준다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.HOLD)
        scenario.completed(team)
        val tick = CompletableFuture.supplyAsync { runBillingTickService() }
        pg.awaitHeld()
        // 정상 경로로는 닿지 않는다 — 구매 회차는 구독마다 하나만 열리고, 구독을 유료로 만드는 것은 그 회차의 승인뿐이다.
        // 방어 분기(already_active)를 지나게 하려고 응답을 붙든 사이 구독을 유료로 돌려 둔다
        jdbcTemplate.update(
            "UPDATE billing_subscriptions SET status = 'ACTIVE', plan_code = 'PRO' WHERE workspace_id = ?",
            team.workspaceId,
        )
        LogCapture(ApplyChargeResultHandler::class).use { results ->
            pg.release()
            tick.get(20, TimeUnit.SECONDS)
            assertThat(results.lines("결제 승인 권한 반영 보류")).singleElement().asString()
                .contains("reason=already_active")
        }

        val attempt = onlyAttempt()
        assertCompensated(attempt)
        assertThat(requireNotNull(cycles.findById(attempt.cycleId)).status).isEqualTo(CycleStatus.REFUNDED)
        val root = rootOf(team)
        assertThat(root.currentPaidCycleId).isNull()
        assertThat(root.currentPeriod).isNull()
    }

    /** 승인은 확정, 권한 지급 없음, 그 승인의 보상 환불이 성공으로 끝났고 대역에 그 주문의 취소 요청이 하나다. */
    private fun assertCompensated(attempt: PaymentAttempt) {
        val settled = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(settled.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(settled.errorCode).isEqualTo(PaymentAttempt.COMPENSATION_REQUIRED)
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(attempt.id))).isNull()
        val refund = requireNotNull(refunds.findEffectSlotByAttemptId(requireNotNull(attempt.id)))
        assertThat(refund.origin).isEqualTo(RefundOrigin.COMPENSATION)
        assertThat(refund.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(refund.amountKrw).isEqualTo(settled.amountKrw)
        assertThat(pg.sentCancels.filter { it.orderId == settled.orderId }).hasSize(1)
        assertThat(pg.cancels.keys.filter { it.orderId == settled.orderId }).hasSize(1)
    }

    private fun renewalAttempt(first: PaymentAttempt): PaymentAttempt = requireNotNull(
        attempts.findById(
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT id FROM billing_payment_attempts WHERE subscription_id = ? AND id <> ?",
                    String::class.java,
                    first.subscriptionId,
                    first.id,
                ),
            ),
        ),
    )

    private fun rootOf(team: BillingScenario.Team) = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))

    private fun recent(): Instant = ScriptedTransactionSource.closedDay()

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
