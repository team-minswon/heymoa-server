package com.heymoa.billing.application

import com.heymoa.billing.application.dto.CompleteBillingSetupCommand
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class ExpireBillingSetupsHandlerIT(
    private val expireBillingSetupsHandler: ExpireBillingSetupsHandler,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val completeBillingSetupService: CompleteBillingSetupService,
    private val setups: SetupRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `만료 sweep 은 시작 전 등록만 닫고 발급을 시작한 등록은 건드리지 않는다`() {
        val created = scenario.create(scenario.team())
        val authorized = scenario.create(scenario.team()).also { scenario.authorize(it) }
        val issuingTeam = scenario.team()
        val issuing = scenario.create(issuingTeam).also { scenario.authorize(it) }
        completeBillingSetupService(
            CompleteBillingSetupCommand(issuingTeam.workspaceId, issuingTeam.adminId, issuing.setupId),
        )

        val closed = expireBillingSetupsHandler.expire(Instant.now() + Duration.ofHours(1))

        assertThat(closed).isEqualTo(2)
        assertThat(statusOf(created.setupId)).isEqualTo(SetupStatus.EXPIRED)
        assertThat(statusOf(authorized.setupId)).isEqualTo(SetupStatus.EXPIRED)
        assertThat(statusOf(issuing.setupId)).isEqualTo(SetupStatus.ISSUING)
    }

    @Test
    fun `복구 tick 이 끝에서 만료된 시작 전 등록을 닫는다`() {
        val created = scenario.create(scenario.team())

        recoverBillingTickService(Instant.now() + Duration.ofHours(1))

        assertThat(statusOf(created.setupId)).isEqualTo(SetupStatus.EXPIRED)
    }

    private fun statusOf(setupId: String) = requireNotNull(setups.findById(setupId)).status
}
