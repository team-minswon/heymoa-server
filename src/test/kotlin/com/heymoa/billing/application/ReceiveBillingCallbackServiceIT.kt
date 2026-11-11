package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingCallbackOutcome
import com.heymoa.billing.application.dto.CompleteBillingSetupCommand
import com.heymoa.billing.application.dto.ReceiveBillingCallbackCommand
import com.heymoa.billing.application.exception.BillingCallbackRejectedException
import com.heymoa.billing.application.exception.BillingSetupNotFoundException
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class ReceiveBillingCallbackServiceIT(
    private val receiveBillingCallbackService: ReceiveBillingCallbackService,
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
    fun `위조한 state 는 등록을 찾지 못한 것으로 거절한다`() {
        val created = scenario.create(scenario.team())

        assertThatThrownBy {
            receiveBillingCallbackService(
                ReceiveBillingCallbackCommand(
                    created.setupId,
                    "forged",
                    BillingCallbackOutcome.SUCCESS,
                    "auth",
                    scenario.customerKeyOf(created),
                    null,
                ),
            )
        }.isInstanceOf(BillingSetupNotFoundException::class.java)
        assertThat(requireNotNull(setups.findById(created.setupId)).status).isEqualTo(SetupStatus.CREATED)
    }

    @Test
    fun `customerKey 가 다르면 인증 결과를 받지 않는다`() {
        val created = scenario.create(scenario.team())

        assertThatThrownBy {
            receiveBillingCallbackService(
                ReceiveBillingCallbackCommand(
                    created.setupId,
                    scenario.stateOf(created),
                    BillingCallbackOutcome.SUCCESS,
                    "auth",
                    "other",
                    null,
                ),
            )
        }.isInstanceOf(BillingCallbackRejectedException::class.java)
    }

    @Test
    fun `같은 callback 재수신은 저장된 수신을 쓰고 다른 authKey 로 덮지 않는다`() {
        val created = scenario.create(scenario.team())
        scenario.authorize(created, authKey = "auth-1")
        val stored = requireNotNull(setups.findById(created.setupId))

        scenario.authorize(created, authKey = "auth-1")
        scenario.authorize(created, authKey = "auth-2")

        val after = requireNotNull(setups.findById(created.setupId))
        assertThat(after.status).isEqualTo(SetupStatus.AUTHORIZED)
        assertThat(after.callbackFingerprint).isEqualTo(stored.callbackFingerprint)
        assertThat(after.authKeyCiphertext).isEqualTo(stored.authKeyCiphertext)
    }

    @Test
    fun `실패 callback 은 시작 전 등록만 정제한 코드로 닫는다`() {
        val created = scenario.create(scenario.team())

        val received = receiveBillingCallbackService(
            ReceiveBillingCallbackCommand(
                created.setupId,
                scenario.stateOf(created),
                BillingCallbackOutcome.FAIL,
                null,
                null,
                "<script>alert</script>",
            ),
        )

        assertThat(received.status).isEqualTo(SetupStatus.CANCELED)
        assertThat(requireNotNull(setups.findById(created.setupId)).failureCode).isEqualTo("PROVIDER_ERROR")
    }

    @Test
    fun `발급을 시작한 등록에 온 실패 callback 은 상태를 되돌리지 않는다`() {
        val team = scenario.team()
        val created = scenario.create(team)
        scenario.authorize(created)
        completeBillingSetupService(CompleteBillingSetupCommand(team.workspaceId, team.adminId, created.setupId))

        receiveBillingCallbackService(
            ReceiveBillingCallbackCommand(
                created.setupId,
                scenario.stateOf(created),
                BillingCallbackOutcome.FAIL,
                null,
                null,
                "PAY_PROCESS_CANCELED",
            ),
        )

        assertThat(requireNotNull(setups.findById(created.setupId)).status).isEqualTo(SetupStatus.ISSUING)
    }
}
