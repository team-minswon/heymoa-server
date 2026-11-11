package com.heymoa.billing.application

import com.heymoa.billing.application.dto.AcknowledgeBillingReviewCommand
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
import com.heymoa.billing.application.exception.BillingRequestKeyConflictException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.BillingReviewKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingOperators
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedTransactionSource
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant

/**
 * 운영자 목록과 「확인함」(APP-1576). 목록은 감시의 수동 확인 대기와 같은 질의라 같은 다섯 가지가 나오고, 확인한 회복 불가 등록·격리 거래·키 삭제는
 * 목록과 감시 건수에서 함께 빠진다. 수동 확인 모양은 `WatchBillingIT` 처럼 실제 구매가 만든 행을 SQL 로 바꿔 만든다.
 */
class AcknowledgeBillingReviewServiceIT(
    private val acknowledgeBillingReviewService: AcknowledgeBillingReviewService,
    private val getBillingReviewsService: GetBillingReviewsService,
    private val watchRepository: BillingWatchRepository,
    private val runBillingTickService: RunBillingTickService,
    private val collectTransactions: CollectTransactionsService,
    private val collectionTick: RunTransactionCollectionTickService,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val source: ScriptedTransactionSource,
    private val jdbcTemplate: JdbcTemplate,
    private val fixtures: Fixtures,
    private val operators: BillingOperators,
) : AbstractIntegrationTest() {
    private lateinit var operatorId: String

    @BeforeEach
    fun reset() {
        pg.reset()
        source.reset()
        operatorId = requireNotNull(fixtures.user().id).also(operators::allow)
    }

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `목록은 감시가 세는 다섯 가지를 보이고 확인함을 남긴 셋은 목록과 감시 건수에서 빠진다`() {
        val team = scenario.team()
        scenario.completed(team)
        runBillingTickService()
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        val paid = attempts.findAllByCycleId(requireNotNull(root.currentPaidCycleId)).single()
        jdbcTemplate.update("UPDATE billing_payment_attempts SET requires_manual_review = true WHERE id = ?", paid.id)
        val methodId = requireNotNull(
            jdbcTemplate.queryForObject(
                "UPDATE billing_payment_methods SET key_deletion_manual_review = true WHERE subscription_id = ? RETURNING id",
                String::class.java,
                root.id,
            ),
        )
        val setupId = scenario.create(scenario.team()).setupId
        jdbcTemplate.update("UPDATE billing_setups SET status = 'ISSUE_UNRECOVERABLE' WHERE id = ?", setupId)
        source.add("t1", Instant.now() - Duration.ofMinutes(30), paymentKey = "pay-none", orderId = "order-none")
        collectTransactions()
        collectionTick()

        val reviews = getBillingReviewsService(operatorId)
        assertThat(reviews.map { it.kind }).containsExactlyInAnyOrder(
            BillingReviewKind.ATTEMPT,
            BillingReviewKind.SETUP,
            BillingReviewKind.REMOTE_TRANSACTION,
            BillingReviewKind.KEY_DELETION,
        )
        val attempt = reviews.single { it.kind == BillingReviewKind.ATTEMPT }
        assertThat(attempt.id).isEqualTo(paid.id)
        assertThat(attempt.workspaceId).isEqualTo(team.workspaceId)
        assertThat(attempt.orderId).isEqualTo(paid.orderId)
        assertThat(attempt.amountKrw).isEqualTo(paid.amountKrw)
        assertThat(attempt.status).isEqualTo("SUCCEEDED")
        val remoteId = reviews.single { it.kind == BillingReviewKind.REMOTE_TRANSACTION }.id
        assertThat(reviews.single { it.kind == BillingReviewKind.REMOTE_TRANSACTION }.reason).isEqualTo("UNMATCHED")

        acknowledge(BillingReviewKind.SETUP, setupId, "ack-1")
        acknowledge(BillingReviewKind.REMOTE_TRANSACTION, remoteId, "ack-2")
        acknowledge(BillingReviewKind.KEY_DELETION, methodId, "ack-3")

        // 상태는 그대로다
        assertThat(
            jdbcTemplate.queryForObject("SELECT status FROM billing_setups WHERE id = ?", String::class.java, setupId),
        )
            .isEqualTo("ISSUE_UNRECOVERABLE")
        assertThat(getBillingReviewsService(operatorId).map { it.kind }).containsExactly(BillingReviewKind.ATTEMPT)
        val now = Instant.now()
        val counts = watchRepository.count(
            now,
            now - Duration.ofMinutes(15),
            now - Duration.ofHours(24),
            "TEST_MONTHLY_V1",
        )
        assertThat(counts.unrecoverableSetups).isZero()
        assertThat(counts.quarantinedTransactions).isZero()
        assertThat(counts.keyDeletionReviews).isZero()
        assertThat(counts.reviewAttempts).isEqualTo(1)
    }

    @Test
    fun `같은 키는 같은 기록이고 이미 확인했거나 승인·환불이면 거절하며 운영자가 아니면 없는 것과 같다`() {
        val setupId = scenario.create(scenario.team()).setupId
        jdbcTemplate.update("UPDATE billing_setups SET status = 'ISSUE_UNRECOVERABLE' WHERE id = ?", setupId)

        val first = acknowledge(BillingReviewKind.SETUP, setupId, "ack-1")
        assertThat(acknowledge(BillingReviewKind.SETUP, setupId, "ack-1")).isEqualTo(first)
        assertThatThrownBy { acknowledge(BillingReviewKind.SETUP, setupId, "ack-1", reason = "다른 사유") }
            .isInstanceOf(BillingRequestKeyConflictException::class.java)
        assertThatThrownBy { acknowledge(BillingReviewKind.SETUP, setupId, "ack-2") }
            .isInstanceOf(BillingStateChangedException::class.java)
        assertThatThrownBy { acknowledge(BillingReviewKind.ATTEMPT, setupId, "ack-3") }
            .isInstanceOf(BillingStateChangedException::class.java)
        assertThatThrownBy {
            acknowledgeBillingReviewService(
                AcknowledgeBillingReviewCommand(
                    requireNotNull(fixtures.user().id),
                    BillingReviewKind.SETUP,
                    setupId,
                    REASON,
                    "x",
                ),
            )
        }
            .isInstanceOf(BillingPaymentNotFoundException::class.java)
        assertThatThrownBy { getBillingReviewsService(requireNotNull(fixtures.user().id)) }
            .isInstanceOf(BillingPaymentNotFoundException::class.java)
        assertThat(
            jdbcTemplate.queryForObject("SELECT count(*) FROM billing_operator_actions", Int::class.java),
        ).isEqualTo(1)
    }

    private fun acknowledge(kind: BillingReviewKind, id: String, requestKey: String, reason: String = REASON) =
        acknowledgeBillingReviewService(AcknowledgeBillingReviewCommand(operatorId, kind, id, reason, requestKey))

    private companion object {
        const val REASON = "PG 관리 화면과 대조함"
    }
}
