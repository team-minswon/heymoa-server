package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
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

class ApplyIssueResultHandlerIT(
    private val applyIssueResultHandler: ApplyIssueResultHandler,
    private val setups: SetupRepository,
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
    fun `root 잠금을 기다리기 전에 등록을 읽은 발급 불명 반영은 먼저 커밋된 발급을 ISSUE_UNKNOWN 으로 되돌리지 않는다`() {
        val team = scenario.team()
        val setupId = scenario.completed(team)
        val setup = requireNotNull(setups.findById(setupId))
        assertThat(setup.status).isEqualTo(SetupStatus.ISSUING)

        val late = transactionTemplate.execute {
            jdbcTemplate.queryForList(
                "SELECT id FROM billing_subscriptions WHERE id = ? FOR UPDATE",
                setup.subscriptionId,
            )
            val unknown = CompletableFuture.runAsync {
                applyIssueResultHandler.apply(
                    setupId,
                    setup.claimGeneration,
                    IssueBillingKeyResult.Unknown(ProviderUnknownReason.TIMEOUT),
                    Instant.now(),
                )
            }
            awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate))
            applyIssueResultHandler.apply(
                setupId,
                setup.claimGeneration,
                IssueBillingKeyResult.Issued(
                    SecretText("bk-race"),
                    setup.providerCustomerKey,
                    MaskedCard("시험카드", "4330****1234", "CREDIT"),
                ),
                Instant.now(),
            )
            unknown
        }
        requireNotNull(late).get(10, TimeUnit.SECONDS)

        assertThat(requireNotNull(setups.findById(setupId)).status).isEqualTo(SetupStatus.ISSUED)
        val prepared = attempts.findAllByCycleId(
            requireNotNull(requireNotNull(setups.findById(setupId)).purchaseCycleId),
        )
        assertThat(prepared.map { it.status }).containsExactly(AttemptStatus.PENDING)
    }
}
