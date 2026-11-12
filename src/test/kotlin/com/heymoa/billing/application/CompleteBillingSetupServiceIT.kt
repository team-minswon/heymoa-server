package com.heymoa.billing.application

import com.heymoa.billing.application.dto.CompleteBillingSetupCommand
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.fixture.BillingFixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class CompleteBillingSetupServiceIT(
    private val completeBillingSetupService: CompleteBillingSetupService,
    private val runBillingTickService: RunBillingTickService,
    private val setups: SetupRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `발급 거절로 시도 없이 남은 OPEN cycle 의 상품 조건이 새 등록과 다르면 그 cycle 을 닫고 새 조건으로 새 cycle 을 연다`() {
        val team = scenario.team()
        val old = issueRejectedCycle(team)
        olderPrice(old)

        val setupId = scenario.completed(team)

        assertThat(requireNotNull(cycles.findById(old)).status).isEqualTo(CycleStatus.ABANDONED)
        val reopened = requireNotNull(requireNotNull(setups.findById(setupId)).purchaseCycleId)
        assertThat(reopened).isNotEqualTo(old)
        assertThat(requireNotNull(cycles.findById(reopened)).amountKrw).isEqualTo(BillingFixtures.PLAN.amountKrw)

        runBillingTickService()

        assertThat(attempts.findAllByCycleId(reopened).single().status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(pg.sentCharges.last().amountKrw).isEqualTo(BillingFixtures.PLAN.amountKrw)
    }

    @Test
    fun `조건이 다른 OPEN cycle 에 확정 실패가 아닌 시도가 있으면 닫지 않고 상태 변경으로 거절한다`() {
        val team = scenario.team()
        val old = declinedCycle(team)
        olderPrice(old)
        // 정상 경로로는 생기지 않는 모양(OPEN cycle 의 승인)을 만들어 닫기 전 검사를 본다. 확정 거절은 cycle 을 닫으므로 다시 연다
        jdbcTemplate.update("UPDATE billing_cycles SET status = 'OPEN' WHERE id = ?", old)
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET status = 'SUCCEEDED', payment_key = 'pay-x', approved_at = now(), " +
                "completed_at = now() WHERE cycle_id = ?",
            old,
        )
        val created = scenario.create(team)
        scenario.authorize(created)

        assertThatThrownBy {
            completeBillingSetupService(CompleteBillingSetupCommand(team.workspaceId, team.adminId, created.setupId))
        }.isInstanceOf(BillingStateChangedException::class.java)
        assertThat(requireNotNull(cycles.findById(old)).status).isEqualTo(CycleStatus.OPEN)
    }

    /** 카드 발급이 확정 거절돼 구매 cycle 이 시도 없이 OPEN 으로 남은 상태. 새 등록이 이 cycle 을 이어 쓰거나(같은 조건) 닫는다. */
    private fun issueRejectedCycle(team: BillingScenario.Team): String {
        pg.nextIssue(ScriptedBillingProvider.Issue.REJECT)
        val setupId = scenario.completed(team)
        runBillingTickService()
        val cycleId = requireNotNull(requireNotNull(setups.findById(setupId)).purchaseCycleId)
        assertThat(requireNotNull(cycles.findById(cycleId)).status).isEqualTo(CycleStatus.OPEN)
        assertThat(attempts.findAllByCycleId(cycleId)).isEmpty()
        return cycleId
    }

    private fun declinedCycle(team: BillingScenario.Team): String {
        pg.nextCharge(Charge.DECLINE)
        val setupId = scenario.completed(team)
        runBillingTickService()
        val cycleId = requireNotNull(requireNotNull(setups.findById(setupId)).purchaseCycleId)
        assertThat(attempts.findAllByCycleId(cycleId).single().status).isEqualTo(AttemptStatus.FAILED)
        return cycleId
    }

    /** 상품표가 바뀌기 전(옛 가격)에 연 cycle 로 만든다. */
    private fun olderPrice(cycleId: String) {
        jdbcTemplate.update(
            "UPDATE billing_cycles SET amount_krw = 5000, " +
                "plan_snapshot = jsonb_set(plan_snapshot, '{amountKrw}', '5000') WHERE id = ?",
            cycleId,
        )
        assertThat(requireNotNull(cycles.findById(cycleId)).amountKrw).isEqualTo(5_000)
    }
}
