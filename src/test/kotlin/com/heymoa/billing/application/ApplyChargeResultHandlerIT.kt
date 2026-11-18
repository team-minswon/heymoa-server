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
import java.time.temporal.ChronoUnit
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class ApplyChargeResultHandlerIT(
    private val applyChargeResultHandler: ApplyChargeResultHandler,
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val recoverBillingChargeTickService: RecoverBillingChargeTickService,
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
        val worker = CompletableFuture.supplyAsync { runBillingTickService() }
        pg.awaitHeld()
        val attempt = onlyAttempt()
        assertThat(attempt.status).isEqualTo(AttemptStatus.PROCESSING)
        val approval = pg.approvals.values.single()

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
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM billing_entitlement_grants WHERE source_kind = 'PAID' AND recording_allowance_ms IS NULL",
                Int::class.java,
            ),
        ).isEqualTo(1)
        assertThat(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).status)
            .isEqualTo(SubscriptionStatus.ACTIVE)
    }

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

        recoverBillingChargeTickService(start + Duration.ofMinutes(5))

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

    @Test
    fun `닫힌 갱신 회차에 늦게 확정된 승인은 권한을 주지 않고 보상 환불로 돌려준다`() {
        val team = scenario.team()
        scenario.completed(team)
        runBillingTickService()
        val first = onlyAttempt()
        val end = requireNotNull(rootOf(team).currentPeriod).end
        runBillingRenewalTickService(end)
        pg.nextCharge(Charge.LOSE_RESPONSE)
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
            recoverBillingChargeTickService(later)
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

    @Test
    fun `거절로 닫은 첫 구매에 늦은 승인이 오면 시도는 거절 그대로 승인 사실만 남기고 권한 없이 보상 환불한다`() {
        val declined = declinedPurchase()
        val approved = lateApproval(declined, "pay-late")
        pg.approvals[ScriptedBillingProvider.Effect(declined.orderId, declined.amountKrw)] = approved

        LogCapture(ApplyChargeResultHandler::class).use { log ->
            approveLate(declined, approved)
            assertThat(log.lines("결제 승인 권한 반영 보류")).singleElement().asString()
                .contains("attemptId=${declined.id}", "reason=approved_after_decline", "refundId=")
            assertThat(log.lines("결제 결과 모순 격리")).isEmpty()
        }

        val recorded = attemptOf(declined)
        assertThat(recorded.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(recorded.errorCode).isEqualTo(declined.errorCode)
        assertThat(recorded.completedAt).isEqualTo(declined.completedAt)
        assertThat(recorded.paymentKey).isEqualTo("pay-late")
        assertThat(recorded.approvedAt).isEqualTo(approved.approvedAt)
        assertThat(recorded.requiresManualReview).isFalse()
        val refund = requireNotNull(refunds.findLatestByAttemptId(requireNotNull(declined.id)))
        assertThat(refund.status).isEqualTo(RefundStatus.PENDING)
        assertThat(refund.origin).isEqualTo(RefundOrigin.COMPENSATION)
        assertThat(refund.reasonCode).isEqualTo("APPROVED_AFTER_DECLINE")
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(declined.id))).isNull()

        runBillingTickService(Instant.now() + Duration.ofMinutes(1))

        assertThat(requireNotNull(refunds.findById(requireNotNull(refund.id))).status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(attemptOf(declined).status).isEqualTo(AttemptStatus.FAILED)
        assertThat(requireNotNull(cycles.findById(declined.cycleId)).status).isEqualTo(CycleStatus.ABANDONED)
        assertThat(requireNotNull(subscriptions.findById(declined.subscriptionId)).status)
            .isEqualTo(SubscriptionStatus.FREE)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT payload->>'proEnded' FROM outbox_events WHERE event_type = 'PAYMENT_REFUNDED_MAIL_REQUESTED'",
                String::class.java,
            ),
        ).isEqualTo("false")
        assertThat(count("billing_entitlement_grants WHERE source_kind = 'PAID'")).isZero()
    }

    @Test
    fun `거절로 닫은 시도의 늦은 승인이 이미 전액 취소돼 있으면 사유를 PG 취소로 남기고 취소 효과를 더 만들지 않는다`() {
        val declined = declinedPurchase()
        val approved = lateApproval(declined, "pay-late", canceled = true)
        pg.approvals[ScriptedBillingProvider.Effect(declined.orderId, declined.amountKrw)] = approved
        pg.cancels[CancelEffect(declined.orderId, declined.amountKrw)] = CancelCompleted("tx-outside", Instant.now())

        approveLate(declined, approved)
        runBillingTickService(Instant.now() + Duration.ofMinutes(1))

        val refund = requireNotNull(refunds.findLatestByAttemptId(requireNotNull(declined.id)))
        assertThat(refund.reasonCode).isEqualTo("CANCELED_AT_PG")
        assertThat(refund.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(refund.remoteTransactionKey).isEqualTo("tx-outside")
        assertThat(pg.cancels).hasSize(1)
        assertThat(attemptOf(declined).status).isEqualTo(AttemptStatus.FAILED)
    }

    @Test
    fun `거절로 닫은 시도의 늦은 승인이 금액이 다르거나 부분 취소거나 다른 결제 키면 돈을 움직이지 않고 격리한다`() {
        val amount = declinedPurchase()
        approveLate(amount, lateApproval(amount, "pay-amount", amount = amount.amountKrw + 1))
        val partial = declinedPurchase()
        approveLate(partial, lateApproval(partial, "pay-partial", partial = true))
        val other = declinedPurchase()
        approveLate(other, lateApproval(other, "pay-first"))

        LogCapture(ApplyChargeResultHandler::class).use { log ->
            approveLate(other, lateApproval(other, "pay-second"))
            assertThat(log.lines("결제 이중 승인 의심")).singleElement().asString().contains("reason=APPROVAL_MISMATCH")
        }

        mapOf(amount to "AMOUNT_MISMATCH", partial to "PARTIALLY_CANCELED", other to "APPROVAL_MISMATCH")
            .forEach { (attempt, code) ->
                val isolated = attemptOf(attempt)
                assertThat(isolated.status).`as`(code).isEqualTo(AttemptStatus.FAILED)
                assertThat(isolated.requiresManualReview).`as`(code).isTrue()
                assertThat(isolated.errorCode).`as`(code).isEqualTo(code)
            }
        assertThat(attemptOf(amount).paymentKey).isNull()
        assertThat(attemptOf(partial).paymentKey).isNull()
        assertThat(attemptOf(other).paymentKey).isEqualTo("pay-first")
        assertThat(count("billing_refunds")).isEqualTo(1)
    }

    @Test
    fun `같은 늦은 승인을 거듭 반영하거나 그 환불이 거절된 뒤 다시 반영해도 환불은 하나다`() {
        val declined = declinedPurchase()
        val approved = lateApproval(declined, "pay-late")
        pg.approvals[ScriptedBillingProvider.Effect(declined.orderId, declined.amountKrw)] = approved

        repeat(2) { approveLate(declined, approved) }
        assertThat(count("billing_refunds")).isEqualTo(1)

        pg.nextCancel(ScriptedBillingProvider.Cancel.REJECT)
        runBillingTickService(Instant.now() + Duration.ofMinutes(1))
        val rejected = requireNotNull(refunds.findLatestByAttemptId(requireNotNull(declined.id)))
        assertThat(rejected.status).isEqualTo(RefundStatus.FAILED)

        approveLate(declined, approved)

        assertThat(count("billing_refunds")).isEqualTo(1)
        assertThat(attemptOf(declined).requiresManualReview).isFalse()
    }

    private fun declinedPurchase(): PaymentAttempt {
        val team = scenario.team()
        pg.nextCharge(Charge.DECLINE)
        scenario.completed(team)
        runBillingTickService()
        val id = jdbcTemplate.queryForObject(
            "SELECT a.id FROM billing_payment_attempts a JOIN billing_subscriptions s ON s.id = a.subscription_id " +
                "WHERE s.workspace_id = ?",
            String::class.java,
            team.workspaceId,
        )
        return requireNotNull(attempts.findById(requireNotNull(id))).also {
            assertThat(it.status).isEqualTo(AttemptStatus.FAILED)
        }
    }

    private fun lateApproval(
        attempt: PaymentAttempt,
        paymentKey: String,
        amount: Long = attempt.amountKrw,
        canceled: Boolean = false,
        partial: Boolean = false,
    ) = ChargeApproved(
        paymentKey,
        Instant.now().truncatedTo(ChronoUnit.MICROS),
        amount,
        canceled = canceled,
        partiallyCanceled = partial,
    )

    private fun approveLate(attempt: PaymentAttempt, approved: ChargeApproved) = applyChargeResultHandler.apply(
        requireNotNull(attempt.id),
        attemptOf(attempt).claimGeneration,
        approved,
        Instant.now(),
    )

    private fun attemptOf(attempt: PaymentAttempt) = requireNotNull(attempts.findById(requireNotNull(attempt.id)))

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
