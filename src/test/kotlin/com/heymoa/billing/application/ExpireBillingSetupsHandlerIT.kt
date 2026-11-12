package com.heymoa.billing.application

import com.heymoa.billing.domain.SetupStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Issue
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class ExpireBillingSetupsHandlerIT(
    private val expireBillingSetupsHandler: ExpireBillingSetupsHandler,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val setups: SetupRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() {
        pg.release()
        pg.verifyNoCallInTransaction()
    }

    @Test
    fun `만료 sweep 은 시작 전 등록만 닫고 리스 안의 발급 중 등록은 건드리지 않는다`() {
        val created = scenario.create(scenario.team())
        val issuingTeam = scenario.team()
        val issuing = scenario.create(issuingTeam)
        pg.nextIssue(Issue.HOLD)
        val submitted = CompletableFuture.supplyAsync { scenario.submit(issuingTeam, issuing.setupId) }
        pg.awaitHeld()

        assertThat(expireBillingSetupsHandler.expire(Instant.now() + Duration.ofMinutes(1))).isEqualTo(0)
        assertThat(statusOf(issuing.setupId)).isEqualTo(SetupStatus.ISSUING)
        pg.release()
        assertThat(submitted.get(10, TimeUnit.SECONDS).setupStatus).isEqualTo(SetupStatus.ISSUED)

        assertThat(expireBillingSetupsHandler.expire(Instant.now() + Duration.ofHours(1))).isEqualTo(1)
        assertThat(statusOf(created.setupId)).isEqualTo(SetupStatus.EXPIRED)
        assertThat(statusOf(issuing.setupId)).isEqualTo(SetupStatus.ISSUED)
    }

    /** 선점한 카드 제출이 결과를 반영하지 못한 채 리스가 지났다(요청 스레드가 죽음). 늦게 온 결과는 무효과다. */
    @Test
    fun `리스가 지난 발급 중 등록은 결과 불명으로 닫고 늦게 온 발급 결과는 반영하지 않는다`() {
        val team = scenario.team()
        val issuing = scenario.create(team)
        pg.nextIssue(Issue.HOLD)
        val submitted = CompletableFuture.supplyAsync { scenario.submit(team, issuing.setupId) }
        pg.awaitHeld()

        recoverBillingTickService(Instant.now() + Duration.ofMinutes(3))
        assertThat(statusOf(issuing.setupId)).isEqualTo(SetupStatus.ISSUE_UNKNOWN)
        pg.release()

        assertThat(submitted.get(10, TimeUnit.SECONDS).setupStatus).isEqualTo(SetupStatus.ISSUE_UNKNOWN)
        assertThat(requireNotNull(setups.findById(issuing.setupId)).issuedMethodId).isNull()
    }

    @Test
    fun `복구 tick 이 끝에서 만료된 시작 전 등록을 닫는다`() {
        val created = scenario.create(scenario.team())

        recoverBillingTickService(Instant.now() + Duration.ofHours(1))

        assertThat(statusOf(created.setupId)).isEqualTo(SetupStatus.EXPIRED)
    }

    private fun statusOf(setupId: String) = requireNotNull(setups.findById(setupId)).status
}
