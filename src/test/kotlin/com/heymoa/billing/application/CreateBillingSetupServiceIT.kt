package com.heymoa.billing.application

import com.heymoa.billing.application.dto.CreateBillingSetupCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingNotAvailableException
import com.heymoa.billing.application.exception.BillingRequestKeyConflictException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.concurrent.runConcurrently
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class CreateBillingSetupServiceIT(
    private val createBillingSetupService: CreateBillingSetupService,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @Test
    fun `두 ADMIN 이 다른 requestKey 로 동시에 열면 진행 중 등록은 하나이고 늦은 쪽은 팀의 처리 중을 받는다`() {
        val team = scenario.team(admins = 2)

        val results = runConcurrently(
            { scenario.create(team, team.adminIds[0]) },
            { scenario.create(team, team.adminIds[1]) },
        )

        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        assertThat(
            results.single {
                it.isFailure
            }.exceptionOrNull(),
        ).isInstanceOf(BillingInProgressException::class.java)
        assertThat(count("billing_setups")).isEqualTo(1)
        assertThat(count("billing_subscriptions")).isEqualTo(1)
    }

    @Test
    fun `같은 requestKey 와 같은 본문은 같은 등록을 돌려주고 등록 파라미터는 다시 주지 않는다`() {
        val team = scenario.team()
        val first = scenario.create(team, requestKey = "key-1")

        val again = scenario.create(team, requestKey = "key-1")

        assertThat(again.setupId).isEqualTo(first.setupId)
        assertThat(first.registration).isNotNull()
        assertThat(again.registration).isNull()
        assertThat(count("billing_setups")).isEqualTo(1)
    }

    @Test
    fun `같은 requestKey 로 다른 본문을 보내면 409 로 거절한다`() {
        val team = scenario.team()
        scenario.create(team, requestKey = "key-1")

        assertThatThrownBy { scenario.create(team, requestKey = "key-1", purpose = SetupPurpose.REPLACE) }
            .isInstanceOf(BillingRequestKeyConflictException::class.java)
    }

    @Test
    fun `서버의 상품 버전과 다르면 등록을 열지 않는다`() {
        val team = scenario.team()

        assertThatThrownBy {
            createBillingSetupService(
                CreateBillingSetupCommand(
                    team.workspaceId,
                    team.adminId,
                    SetupPurpose.PURCHASE,
                    "key",
                    "OLD_V0",
                    BillingScenario.AGREEMENT_VERSION,
                ),
            )
        }.isInstanceOf(BillingStateChangedException::class.java)
        assertThat(count("billing_setups")).isZero()
    }

    @Test
    fun `등록은 금액과 안내 유형을 굳히고 state 원문은 저장하지 않는다`() {
        val team = scenario.team()

        val created = scenario.create(team)

        assertThat(created.status).isEqualTo(SetupStatus.CREATED)
        assertThat(created.amountKrw).isEqualTo(9_900)
        assertThat(created.testPaymentNotice).isNotNull()
        val digest = jdbcTemplate.queryForObject(
            "SELECT state_digest FROM billing_setups WHERE id = ?",
            ByteArray::class.java,
            created.setupId,
        )
        assertThat(String(requireNotNull(digest), Charsets.ISO_8859_1)).doesNotContain(scenario.stateOf(created))
    }

    @Test
    fun `집행 대상이 아닌 공간은 등록을 거절하고 root 를 만들지 않는다`() {
        val team = scenario.team(enforce = false)

        assertThatThrownBy { scenario.create(team) }.isInstanceOf(BillingNotAvailableException::class.java)
        assertThat(count("billing_subscriptions")).isZero()
    }

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))
}
