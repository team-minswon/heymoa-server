package com.heymoa.billing.application

import com.heymoa.billing.domain.ProviderScope
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.shared.infra.BillingCollectionProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.EnforcedBillingWorkspaces.Companion.OTHER_WORKSPACE_ID
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedTransactionSource
import com.heymoa.support.fixture.BillingFixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 거래 수집(APP-1561). 최근 기간을 통째로 읽어 staging 에 upsert 하는지, 도중에 못 읽으면 다음 회차가 처음부터 다시 읽어 빠짐이 없는지,
 * 다시 읽어도 이미 분류·적용된 행이 되돌아가지 않는지를 실제 PostgreSQL 로 본다. PG 장부는 [ScriptedTransactionSource] 다.
 */
class CollectTransactionsServiceIT(
    private val collect: CollectTransactionsService,
    private val tick: RunTransactionCollectionTickService,
    private val source: ScriptedTransactionSource,
    private val billing: BillingFixtures,
    private val enforced: EnforcedBillingWorkspaces,
    private val properties: BillingCollectionProperties,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    private val base = Instant.now().minus(Duration.ofHours(3)).truncatedTo(ChronoUnit.HOURS)

    @BeforeEach
    fun reset() {
        source.reset()
        enforced.enforce(OTHER_WORKSPACE_ID)
    }

    @AfterEach
    fun verify() = source.verifyNoCallInTransaction()

    @Test
    fun `짧은 페이지에서 끝내지 않고 PG 가 더 없다고 할 때까지 읽고 다시 읽으면 중복 없이 흡수한다`() {
        payment()
        ledger(3)
        // 첫 페이지만 한 건짜리 짧은 페이지다. 끝이 아니라 그 뒤를 이어 묻는다
        source.nextResults += TransactionPageResult.Page(listOf(source.ledger[0]), "k1", false)

        assertThat(collect()).isEqualTo(3)
        assertThat(stagedKeys()).containsExactly("k1", "k2", "k3")
        // 짧은 페이지 · 나머지 둘 · 빈 페이지(끝)
        assertThat(source.listRequests.get()).isEqualTo(3)

        assertThat(collect()).isZero()
        assertThat(stagedKeys()).hasSize(3)
    }

    @Test
    fun `같은 거래를 다시 읽어도 이미 분류·적용·격리한 행의 상태를 되돌리지 않는다`() {
        payment()
        // 우리 시도와 이어지지 않는 거래라 분류가 격리한다
        ledger(2)
        collect()
        tick()
        val classified = statuses()
        assertThat(classified.values).containsOnly("QUARANTINED")

        collect()
        tick()

        assertThat(statuses()).isEqualTo(classified)
    }

    @Test
    fun `도중에 페이지를 못 읽으면 그 회차는 멈추고 다음 회차가 같은 기간을 처음부터 다시 읽어 빠짐이 없다`() {
        payment()
        ledger(2)
        source.nextResults += TransactionPageResult.Page(listOf(source.ledger[0]), "k1", false)
        source.nextResults += TransactionPageResult.Unreadable(ProviderUnknownReason.SERVER_ERROR)

        assertThat(collect()).isEqualTo(1)
        assertThat(stagedKeys()).containsExactly("k1")

        val starts = CopyOnWriteArrayList<String?>()
        source.beforeList = { starts += it.startingAfter }
        assertThat(collect()).isEqualTo(1)
        assertThat(stagedKeys()).containsExactly("k1", "k2")
        // 이어 읽기 없이 처음(cursor 없음)부터다
        assertThat(starts.first()).isNull()
    }

    @Test
    fun `페이지 상한에 닿으면 더 묻지 않고 멈춘다`() {
        payment()
        ledger(1)
        repeat(properties.maxPages + 1) {
            source.nextResults += TransactionPageResult.Page(listOf(source.ledger[0]), "k1", false)
        }

        collect()

        assertThat(source.listRequests.get()).isEqualTo(properties.maxPages)
        assertThat(stagedKeys()).containsExactly("k1")
    }

    @Test
    fun `다른 상점의 거래가 섞인 페이지는 저장하지 않고 멈춘다`() {
        payment()
        ledger(1)
        source.nextResults +=
            TransactionPageResult.Page(listOf(source.ledger[0].copy(merchantId = "other-mid")), "k1", false)

        collect()

        assertThat(stagedKeys()).isEmpty()
        assertThat(source.listRequests.get()).isEqualTo(1)
    }

    @Test
    fun `최근 lookback 만 묻고 결제 행이 없거나 어댑터가 다른 상점이면 묻지 않는다`() {
        ledger(1)
        assertThat(collect()).isZero()
        assertThat(source.listRequests.get()).isZero()

        // 결제 행은 있지만 어댑터의 자격증명이 다른 상점이다(옛 상점 등)
        payment(ProviderScope(BillingProvider.FAKE, BillingMode.TEST, "old-mid"))
        assertThat(collect()).isZero()
        assertThat(source.listRequests.get()).isZero()

        payment()
        val requests = CopyOnWriteArrayList<ListTransactionsRequest>()
        source.beforeList = { requests += it }
        val before = Instant.now()
        collect()
        assertThat(requests.first().end).isAfterOrEqualTo(before)
        assertThat(Duration.between(requests.first().start, requests.first().end)).isEqualTo(properties.lookback)
    }

    private fun payment(scope: ProviderScope = ScriptedBillingProvider.SCOPE) {
        val root = billing.root(scope = scope)
        billing.attempt(billing.cycle(root), billing.method(root))
    }

    private fun ledger(count: Int) = (1..count).forEach {
        source.add(
            "k$it",
            base + Duration.ofMinutes(it.toLong()),
            paymentKey = "pay-none-$it",
            orderId = "order-none-$it",
        )
    }

    private fun stagedKeys(): List<String> = jdbcTemplate.queryForList(
        "SELECT remote_record_key FROM billing_remote_transactions ORDER BY remote_record_key",
        String::class.java,
    ).filterNotNull()

    private fun statuses(): Map<String, String> = jdbcTemplate.queryForList(
        "SELECT remote_record_key, status FROM billing_remote_transactions",
    ).associate { it["remote_record_key"] as String to it["status"] as String }
}
