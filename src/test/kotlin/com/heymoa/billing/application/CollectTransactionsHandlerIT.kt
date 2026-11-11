package com.heymoa.billing.application

import com.heymoa.billing.domain.RemoteTransactionStatus
import com.heymoa.billing.domain.ScanBlockReason
import com.heymoa.billing.domain.ScanStatus
import com.heymoa.billing.domain.TransactionScan
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.ScriptedTransactionSource
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 거래 수집의 페이지 checkpoint(APP-1561). staging 저장과 cursor 전진이 한 TX 인지, 중간에 죽어도 누락·중복이 없는지, 두 작업자가
 * 겨뤄도 페이지가 한 번만 저장되는지를 실제 PostgreSQL 로 본다. PG 장부는 [ScriptedTransactionSource] 다.
 */
class CollectTransactionsHandlerIT(
    private val createScan: CreateTransactionScanService,
    private val tick: RunTransactionCollectionTickService,
    private val collect: CollectTransactionsHandler,
    private val repository: TransactionCollectionRepository,
    private val source: ScriptedTransactionSource,
    private val jdbcTemplate: JdbcTemplate,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    private val base = Instant.now().minus(Duration.ofHours(3)).truncatedTo(ChronoUnit.HOURS)
    private val windowEnd = base + Duration.ofHours(1)

    @BeforeEach
    fun reset() = source.reset()

    @AfterEach
    fun verify() = source.verifyNoCallInTransaction()

    @Test
    fun `짧은 페이지·중복뿐인 페이지에서 끝내지 않고 PG 가 더 없다고 할 때만 끝낸다`() {
        ledger(5)

        val first = scan()
        tick()

        assertThat(scanOf(first)).satisfies({
            assertThat(it.status).isEqualTo(ScanStatus.COMPLETED)
            // 2·2·1(짧은 페이지)·0(끝)
            assertThat(it.pageNumber).isEqualTo(4)
            assertThat(it.insertedCount).isEqualTo(5)
            assertThat(it.startingAfter).isEqualTo("k5")
        })
        assertThat(stagedKeys()).containsExactly("k1", "k2", "k3", "k4", "k5")

        // 같은 기간을 다시 훑으면 모두 중복이지만 끝까지 읽는다
        val again = scan()
        tick()
        assertThat(scanOf(again)).satisfies({
            assertThat(it.status).isEqualTo(ScanStatus.COMPLETED)
            assertThat(it.pageNumber).isEqualTo(4)
            assertThat(it.fetchedCount).isEqualTo(5)
            assertThat(it.insertedCount).isZero()
        })
        assertThat(stagedKeys()).hasSize(5)
    }

    @Test
    fun `저장 커밋 직전에 TX 가 깨지면 그 페이지는 cursor 와 함께 사라지고 재개가 누락 없이 다시 읽는다`() {
        ledger(5)
        val scan = scan()
        failCommitOfPage(2) {
            tick()

            // 첫 페이지만 커밋됐고 둘째 페이지의 staging 도 cursor 도 없다
            assertThat(stagedKeys()).containsExactly("k1", "k2")
            assertThat(scanOf(scan).startingAfter).isEqualTo("k2")
            assertThat(scanOf(scan).status).isEqualTo(ScanStatus.PROCESSING)
        }

        tick(afterLease())

        assertThat(scanOf(scan).status).isEqualTo(ScanStatus.COMPLETED)
        assertThat(stagedKeys()).containsExactly("k1", "k2", "k3", "k4", "k5")
        assertThat(scanOf(scan).insertedCount).isEqualTo(5)
        assertThat(scanOf(scan).claimGeneration).isEqualTo(2)
    }

    @Test
    fun `저장 커밋 직후 죽으면 재개는 커밋한 cursor 다음부터 읽어 중복 저장이 없다`() {
        ledger(5)
        val scan = scan()
        val calls = AtomicInteger()
        // 둘째 조회에서 작업자가 죽는다(예외가 tick 밖으로 빠지고 scan 은 리스를 쥔 채 남는다)
        source.beforeList = { if (calls.incrementAndGet() == 2) throw IllegalStateException("작업자 종료") }

        tick()
        assertThat(stagedKeys()).containsExactly("k1", "k2")
        source.beforeList = {}

        tick(afterLease())

        assertThat(scanOf(scan)).satisfies({
            assertThat(it.status).isEqualTo(ScanStatus.COMPLETED)
            assertThat(it.fetchedCount).isEqualTo(5)
            assertThat(it.insertedCount).isEqualTo(5)
        })
        assertThat(stagedKeys()).containsExactly("k1", "k2", "k3", "k4", "k5")
    }

    @Test
    fun `같은 scan 의 같은 페이지를 두 작업자가 겨뤄도 저장과 cursor 전진은 새 세대 한 번이다`() {
        ledger(3)
        val created = scan()
        val now = Instant.now()
        val stale = repository.claimScans(now, now + LEASE, 10).single()
        val current = repository.claimScans(
            now + LEASE + Duration.ofSeconds(1),
            now + LEASE.multipliedBy(3),
            10,
        ).single()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures = transactionTemplate.execute {
                jdbcTemplate.queryForList(
                    "SELECT id FROM billing_transaction_scans WHERE id = ? FOR UPDATE",
                    created.id,
                )
                val futures = listOf(stale, current).map { pool.submit { collect.collect(it, Clock.systemUTC()) } }
                // 둘 다 같은 첫 페이지를 받았다. 새 작업자는 저장 잠금 앞에 줄을 서고, 옛 작업자는 세대 조건에 걸려 잠글 행이 없어
                // 기다리지 않고 물러난다(잠금을 쥔 이 TX 가 커밋되기 전에 끝난다)
                awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate))
                futures[0].get(10, TimeUnit.SECONDS)
                assertThat(futures[1].isDone).isFalse()
                futures
            }
            requireNotNull(futures).forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }

        assertThat(scanOf(created)).satisfies({
            assertThat(it.status).isEqualTo(ScanStatus.COMPLETED)
            assertThat(it.claimGeneration).isEqualTo(2)
            // 새 작업자 혼자 2·1·0 세 페이지를 읽었다. 옛 작업자가 같이 저장했으면 페이지·조회 건수가 늘어난다
            assertThat(it.pageNumber).isEqualTo(3)
            assertThat(it.fetchedCount).isEqualTo(3)
            assertThat(it.insertedCount).isEqualTo(3)
        })
        assertThat(stagedKeys()).containsExactly("k1", "k2", "k3")
    }

    @Test
    fun `리스가 지난 뒤 옛 작업자의 늦은 결과는 새 작업자가 전진시킨 cursor 를 되돌리지 못한다`() {
        ledger(3)
        val created = scan()
        val entered = CountDownLatch(1)
        val released = CountDownLatch(1)
        val calls = AtomicInteger()
        source.beforeList = {
            if (calls.incrementAndGet() == 1) {
                entered.countDown()
                check(released.await(10, TimeUnit.SECONDS))
            }
        }
        val pool = Executors.newSingleThreadExecutor()
        try {
            val old = pool.submit { tick() }
            check(entered.await(10, TimeUnit.SECONDS))

            tick(afterLease())
            assertThat(scanOf(created).status).isEqualTo(ScanStatus.COMPLETED)

            released.countDown()
            old.get(10, TimeUnit.SECONDS)
        } finally {
            pool.shutdownNow()
        }

        assertThat(scanOf(created)).satisfies({
            assertThat(it.status).isEqualTo(ScanStatus.COMPLETED)
            assertThat(it.startingAfter).isEqualTo("k3")
            assertThat(it.claimGeneration).isEqualTo(2)
            assertThat(it.fetchedCount).isEqualTo(3)
        })
    }

    @Test
    fun `cursor 가 전진하지 않거나 되돌아오면 완료가 아니라 BLOCKED 로 멈춘다`() {
        ledger(3)
        val stuck = scan()
        tickPages(1, stuck)
        // 이미 지난 거래(k1)를 다음 페이지로 돌려준다
        source.nextResults += TransactionPageResult.Page(listOf(source.ledger[0]), "k1", false)

        tick(afterLease())

        assertThat(scanOf(stuck).status).isEqualTo(ScanStatus.BLOCKED)
        assertThat(scanOf(stuck).errorCode).isEqualTo(ScanBlockReason.CURSOR_NOT_ADVANCING.name)
        assertThat(scanOf(stuck).startingAfter).isEqualTo("k2")
    }

    @Test
    fun `조회 조건 지문이 달라지면 저장된 cursor 로 이어 가지 않는다`() {
        ledger(3)
        val scan = scan()
        tickPages(1, scan)
        source.requestContractVersion = "fake-transactions-v2"

        tick(afterLease())

        assertThat(scanOf(scan).status).isEqualTo(ScanStatus.BLOCKED)
        assertThat(scanOf(scan).errorCode).isEqualTo(ScanBlockReason.QUERY_FINGERPRINT_MISMATCH.name)
        assertThat(source.listRequests.get()).isEqualTo(2)
    }

    @Test
    fun `페이지를 못 읽으면 cursor 를 그대로 두고 나중에 같은 cursor 로 다시 묻는다`() {
        ledger(3)
        val scan = scan()
        source.nextResults += TransactionPageResult.Unreadable(ProviderUnknownReason.SERVER_ERROR)

        tick()
        assertThat(scanOf(scan).status).isEqualTo(ScanStatus.PENDING)
        assertThat(scanOf(scan).startingAfter).isNull()
        assertThat(scanOf(scan).errorCode).isEqualTo("SERVER_ERROR")

        tick(Instant.now() + Duration.ofMinutes(2))
        assertThat(scanOf(scan).status).isEqualTo(ScanStatus.COMPLETED)
        assertThat(stagedKeys()).hasSize(3)
    }

    @Test
    fun `지난 cursor 앞에 늦게 생긴 기록은 같은 기간의 새 scan 이 찾고 이미 본 거래는 키로 흡수한다`() {
        ledger(3)
        scan()
        tick()
        source.add("k0", base + Duration.ofSeconds(30))

        val late = scan()
        tick()

        assertThat(scanOf(late).insertedCount).isEqualTo(1)
        assertThat(scanOf(late).fetchedCount).isEqualTo(4)
        assertThat(stagedKeys()).containsExactly("k0", "k1", "k2", "k3")
        assertThat(repository.countStagedByStatus(late.id)).containsOnlyKeys(RemoteTransactionStatus.QUARANTINED)
    }

    @Test
    fun `다른 상점의 거래가 섞인 페이지는 저장하지 않고 멈춘다`() {
        ledger(1)
        val scan = scan()
        source.nextResults += TransactionPageResult.Page(
            listOf(source.ledger[0].copy(merchantId = "other-mid")),
            "k1",
            false,
        )

        tick()

        assertThat(scanOf(scan).status).isEqualTo(ScanStatus.BLOCKED)
        assertThat(scanOf(scan).errorCode).isEqualTo(ScanBlockReason.SCOPE_MISMATCH.name)
        assertThat(stagedKeys()).isEmpty()
    }

    @Test
    fun `조회 가능 범위 밖의 앞부분은 coverage gap 으로 남기고 그 뒤만 묻는다`() {
        source.lookback = Duration.ofHours(2) + Duration.ofMinutes(30)

        val scan = scan()

        assertThat(scan.coverageGap).isNotNull()
        assertThat(scan.coverageStart).isAfter(base)
        assertThat(scan.windowStart).isEqualTo(base)
    }

    private fun ledger(count: Int) = (1..count).forEach { source.add("k$it", base + Duration.ofMinutes(it.toLong())) }

    private fun scan(): TransactionScan = createScan(BillingProvider.FAKE, base, windowEnd, pageLimit = 2)

    private fun scanOf(scan: TransactionScan) = requireNotNull(repository.findScan(scan.id))

    private fun stagedKeys(): List<String> = jdbcTemplate.queryForList(
        "SELECT remote_record_key FROM billing_remote_transactions ORDER BY remote_record_key",
        String::class.java,
    ).filterNotNull()

    private fun afterLease() = Instant.now() + LEASE + Duration.ofSeconds(5)

    /** [pages] 페이지만 읽고 그 작업자가 멈춘(리스를 쥔 채 남은) 상태를 만든다. */
    private fun tickPages(pages: Int, scan: TransactionScan) {
        val calls = AtomicInteger()
        source.beforeList = { if (calls.incrementAndGet() > pages) throw IllegalStateException("작업자 종료") }
        tick()
        source.beforeList = {}
        assertThat(scanOf(scan).pageNumber).isEqualTo(pages)
    }

    /** [page] 번째 페이지의 저장 TX 를 scan 행 갱신에서 실제로 깨뜨린다(staging INSERT 뒤, 커밋 전). */
    private fun failCommitOfPage(page: Int, block: () -> Unit) {
        jdbcTemplate.execute(
            """
            CREATE OR REPLACE FUNCTION test_fail_scan_page() RETURNS trigger AS ${'$'}${'$'}
            BEGIN
              IF NEW.page_number = $page AND OLD.page_number = ${page - 1} THEN RAISE EXCEPTION 'injected commit failure'; END IF;
              RETURN NEW;
            END ${'$'}${'$'} LANGUAGE plpgsql
            """.trimIndent(),
        )
        jdbcTemplate.execute(
            "CREATE TRIGGER test_fail_scan_page BEFORE UPDATE ON billing_transaction_scans " +
                "FOR EACH ROW EXECUTE FUNCTION test_fail_scan_page()",
        )
        try {
            block()
        } finally {
            jdbcTemplate.execute("DROP TRIGGER IF EXISTS test_fail_scan_page ON billing_transaction_scans")
            jdbcTemplate.execute("DROP FUNCTION IF EXISTS test_fail_scan_page()")
        }
    }

    private companion object {
        val LEASE: Duration = Duration.ofMinutes(2)
    }
}
