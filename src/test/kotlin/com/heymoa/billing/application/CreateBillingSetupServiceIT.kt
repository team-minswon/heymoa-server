package com.heymoa.billing.application

import com.heymoa.billing.application.dto.CancelBillingSetupCommand
import com.heymoa.billing.application.dto.CreateBillingSetupCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingNotAvailableException
import com.heymoa.billing.application.exception.BillingRequestKeyConflictException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.shared.domain.BillingMode
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import com.heymoa.support.fixture.BillingFixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CreateBillingSetupServiceIT(
    private val createBillingSetupService: CreateBillingSetupService,
    private val cancelBillingSetupService: CancelBillingSetupService,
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
    fun `유료 구독이 없으면 카드 교체 등록을 열지 않는다`() {
        val team = scenario.team()

        assertThatThrownBy { scenario.create(team, purpose = SetupPurpose.REPLACE) }
            .isInstanceOf(BillingStateChangedException::class.java)
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM billing_setups", Int::class.java)).isZero()
    }

    @Test
    fun `새 구독의 계약 상점은 설정의 공통 값이 아니라 고른 PG 어댑터가 선언한 상점이다`() {
        val team = scenario.team()

        scenario.create(team)

        val scope = jdbcTemplate.queryForMap("SELECT provider, mode, merchant_id FROM billing_contracts")
        assertThat(scope).containsEntry("provider", "FAKE").containsEntry("mode", "TEST")
            .containsEntry("merchant_id", ScriptedBillingProvider.SCOPE.merchantId)
    }

    @Test
    fun `고른 PG 어댑터가 상점을 선언하지 않으면 구매를 시작하지 않는다`() {
        val team = scenario.team()
        pg.merchantScope = null

        assertThatThrownBy { scenario.create(team) }.isInstanceOf(BillingNotAvailableException::class.java)
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM billing_subscriptions", Int::class.java)).isZero()
    }

    /** D04 8번. 시험 상점으로 계약이 붙은 Free 공간도 어댑터가 다른 상점·모드를 선언하면 새 구매에서 새 계약이 붙는다. */
    @Test
    fun `붙은 계약이 지금 어댑터의 상점·모드와 다르면 새 구매에서 새 계약을 붙인다`() {
        val team = scenario.team()
        val first = scenario.create(team)
        cancelBillingSetupService(CancelBillingSetupCommand(team.workspaceId, team.adminId, first.setupId))
        val live = ScriptedBillingProvider.SCOPE.copy(mode = BillingMode.LIVE, merchantId = "scripted-live-mid")
        pg.merchantScope = live

        val second = scenario.create(team)

        val contracts = jdbcTemplate.queryForList(
            "SELECT c.id, c.mode, c.merchant_id FROM billing_contracts c ORDER BY c.created_at",
        )
        assertThat(contracts.map { it["mode"] to it["merchant_id"] }).containsExactly(
            "TEST" to ScriptedBillingProvider.SCOPE.merchantId,
            "LIVE" to live.merchantId,
        )
        val active = jdbcTemplate.queryForObject(
            "SELECT active_contract_id FROM billing_subscriptions",
            String::class.java,
        )
        val setupContract = jdbcTemplate.queryForObject(
            "SELECT contract_id FROM billing_setups WHERE id = ?",
            String::class.java,
            second.setupId,
        )
        assertThat(active).isEqualTo(contracts.last()["id"]).isEqualTo(setupContract)
    }

    @Test
    fun `시험 결제 안내는 모드가 아니라 어댑터가 선언한 값을 굳힌다`() {
        pg.notice = TestPaymentNotice.REAL_CARD_CHARGE_AUTO_CANCEL

        val created = scenario.create(scenario.team())

        assertThat(created.testPaymentNotice).isEqualTo(TestPaymentNotice.REAL_CARD_CHARGE_AUTO_CANCEL)
    }

    @Test
    fun `두 ADMIN 이 다른 requestKey 로 동시에 열면 진행 중 등록은 하나이고 늦은 쪽은 팀의 처리 중을 받는다`() {
        val team = scenario.team(admins = 2)

        // 둘 다 workspace 잠금 뒤에 줄 선 것을 DB 로 확인한 뒤 놓는다 — 시작선만 맞추면 순차로 끝나도 통과한다
        val pool = Executors.newFixedThreadPool(2)
        val results = try {
            val waiting = transactionTemplate.execute {
                jdbcTemplate.queryForList("SELECT id FROM workspaces WHERE id = ? FOR UPDATE", team.workspaceId)
                val calls = team.adminIds.map { admin ->
                    pool.submit<Result<Any>> { runCatching { scenario.create(team, admin) } }
                }
                awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate), count = 2)
                calls
            }
            requireNotNull(waiting).map { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }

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
        assertThat(created.amountKrw).isEqualTo(BillingFixtures.PLAN.amountKrw)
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
