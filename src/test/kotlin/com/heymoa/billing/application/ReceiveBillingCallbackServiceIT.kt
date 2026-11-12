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
import org.springframework.jdbc.core.JdbcTemplate

class ReceiveBillingCallbackServiceIT(
    private val receiveBillingCallbackService: ReceiveBillingCallbackService,
    private val completeBillingSetupService: CompleteBillingSetupService,
    private val setups: SetupRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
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

    /** state 와 경로의 setupId 는 같은 등록이어야 한다. 진짜 state 를 남의 등록 id 에 붙여도 어느 쪽도 바뀌지 않는다(V03 G9). */
    @Test
    fun `다른 등록의 진짜 state 를 붙이면 거절하고 두 등록 모두 그대로다`() {
        val mine = scenario.create(scenario.team())
        val theirs = scenario.create(scenario.team())

        assertThatThrownBy {
            receiveBillingCallbackService(
                ReceiveBillingCallbackCommand(
                    theirs.setupId,
                    scenario.stateOf(mine),
                    BillingCallbackOutcome.SUCCESS,
                    "auth",
                    scenario.customerKeyOf(mine),
                    null,
                ),
            )
        }.isInstanceOf(BillingSetupNotFoundException::class.java)
        listOf(mine, theirs).forEach {
            assertThat(requireNotNull(setups.findById(it.setupId)).status).isEqualTo(SetupStatus.CREATED)
        }
    }

    @Test
    fun `만료 시각이 지난 등록은 맞는 state 로 와도 인증을 반영하지 않고 만료로 닫는다`() {
        val created = scenario.create(scenario.team())
        jdbcTemplate.update(
            "UPDATE billing_setups SET expires_at = now() - interval '1 second' WHERE id = ?",
            created.setupId,
        )

        val received = scenario.authorize(created)

        assertThat(received.status).isEqualTo(SetupStatus.EXPIRED)
        val after = requireNotNull(setups.findById(created.setupId))
        assertThat(after.status).isEqualTo(SetupStatus.EXPIRED)
        assertThat(after.returnedKeyCiphertext).isNull()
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
    fun `같은 callback 재수신은 저장된 수신을 쓰고 다른 빌링키로 덮지 않는다`() {
        val created = scenario.create(scenario.team())
        scenario.authorize(created, billingKey = "bk-1")
        val stored = requireNotNull(setups.findById(created.setupId))

        scenario.authorize(created, billingKey = "bk-1")
        scenario.authorize(created, billingKey = "bk-2")

        val after = requireNotNull(setups.findById(created.setupId))
        assertThat(after.status).isEqualTo(SetupStatus.AUTHORIZED)
        assertThat(after.callbackFingerprint).isEqualTo(stored.callbackFingerprint)
        assertThat(after.returnedKeyCiphertext).isEqualTo(stored.returnedKeyCiphertext)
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
