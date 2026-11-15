package com.heymoa.billing.application

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteApplyCode
import com.heymoa.billing.domain.TransactionDays
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.EnforcedBillingWorkspaces.Companion.OTHER_WORKSPACE_ID
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.billing.ScriptedTransactionSource
import com.heymoa.support.fixture.BillingFixtures
import io.micrometer.core.instrument.Metrics
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import ch.qos.logback.classic.Logger as LogbackLogger

/**
 * 거래 수집(APP-1561, 날짜 단위는 APP-1585). 닫힌 날만 날마다 통째로 읽는지, 덜 읽은 날을 지표로 가르고 다음 수집이 다시 읽는지, 한 번도 다
 * 읽지 못한 날이 읽는 창 밖으로 밀려나면 알리는지, 다시 읽어도 같은 거래가 한 번만 저장·적용되는지를 실제 PostgreSQL 로 본다.
 * PG 장부는 [ScriptedTransactionSource] 다.
 */
class CollectTransactionsServiceIT(
    private val collect: CollectTransactionsService,
    private val tick: RunTransactionCollectionTickService,
    private val runBillingTickService: RunBillingTickService,
    private val source: ScriptedTransactionSource,
    private val pg: ScriptedBillingProvider,
    private val attempts: PaymentAttemptRepository,
    private val scenario: BillingScenario,
    private val billing: BillingFixtures,
    private val enforced: EnforcedBillingWorkspaces,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() {
        source.reset()
        pg.reset()
        enforced.enforce(OTHER_WORKSPACE_ID)
    }

    @AfterEach
    fun verify() = source.verifyNoCallInTransaction()

    @Test
    fun `오늘은 읽지 않고 어제부터 사흘을 최근 날부터 읽으며 어제는 한국 자정으로 정한다`() {
        payment()

        collect(at("2026-11-12T23:59:59+09:00"))
        assertThat(source.listedDays).containsExactly(day("2026-11-11"), day("2026-11-10"), day("2026-11-09"))

        source.listedDays.clear()
        // UTC 로는 아직 11-12 지만 한국은 11-13 이다
        collect(at("2026-11-13T00:00:00+09:00"))
        assertThat(source.listedDays).containsExactly(day("2026-11-12"), day("2026-11-11"), day("2026-11-10"))
    }

    @Test
    fun `하루의 거래를 최신순으로 받아도 그날 전부를 저장하고 다시 읽으면 중복 없이 흡수하며 오늘 거래는 읽지 않는다`() {
        payment()
        val closed = ScriptedTransactionSource.closedDay()
        (1..3).forEach { source.add("k$it", closed + Duration.ofSeconds(it.toLong()), orderId = "order-none-$it") }
        source.add("today", Instant.now(), orderId = "order-none-today")

        assertThat(collect()).isEqualTo(3)
        assertThat(stagedKeys()).containsExactly("k1", "k2", "k3")

        assertThat(collect()).isZero()
        assertThat(stagedKeys()).containsExactly("k1", "k2", "k3")
    }

    @Test
    fun `덜 읽은 날은 지표가 덜 읽음을 내고 다음 수집이 다시 읽어 다 읽음이 되며 이미 읽은 거래는 한 번만 적용된다`() {
        val attempt = unknownPurchase()
        val at = ScriptedTransactionSource.closedDay()
        val day = TransactionDays.of(at)
        val approval = source.add(
            "t1",
            at,
            "DONE",
            attempt.amountKrw,
            pg.approvals.values.single().paymentKey,
            attempt.orderId,
        )
        source.add("t2", at + Duration.ofMinutes(1), orderId = "order-none")
        // 그날을 읽다가 끊겼다. 끊기기 전에 읽은 승인은 저장된다
        source.nextResults[day] = TransactionDayResult.Incomplete("SERVER_ERROR", listOf(approval))
        val incomplete = dayResults(BillingMetrics.DAY_INCOMPLETE)
        val complete = dayResults(BillingMetrics.DAY_COMPLETE)

        collect()
        tick()

        assertThat(dayResults(BillingMetrics.DAY_INCOMPLETE)).isEqualTo(incomplete + 1)
        assertThat(stagedKeys()).containsExactly("t1")
        assertThat(applyCode("t1")).isEqualTo(RemoteApplyCode.EFFECT_APPLIED.name)
        assertThat(readAt(day)).isNull()
        val finds = pg.findRequests.get()

        collect()
        tick()

        assertThat(dayResults(BillingMetrics.DAY_INCOMPLETE)).isEqualTo(incomplete + 1)
        assertThat(dayResults(BillingMetrics.DAY_COMPLETE)).isEqualTo(complete + 5)
        assertThat(stagedKeys()).containsExactly("t1", "t2")
        assertThat(readAt(day)).isNotNull()
        // 다시 읽은 승인은 새 행이 아니라 적용도 조회도 다시 하지 않는다
        assertThat(applyCode("t1")).isEqualTo(RemoteApplyCode.EFFECT_APPLIED.name)
        assertThat(pg.findRequests.get()).isEqualTo(finds)
        assertThat(paidGrants()).isEqualTo(1)
    }

    @Test
    fun `한 번도 다 읽지 못한 날이 사흘 창 밖으로 밀려나면 더 읽지 않고 놓침으로 알리고 다 읽은 날은 알리지 않는다`() {
        payment()
        val now = at("2026-11-12T12:00:00+09:00")
        source.nextResults[day("2026-11-09")] = TransactionDayResult.Incomplete("SERVER_ERROR")
        val expired = dayResults(BillingMetrics.DAY_EXPIRED)
        collect(now)
        assertThat(dayResults(BillingMetrics.DAY_EXPIRED)).isEqualTo(expired)

        source.listedDays.clear()
        collect(Clock.offset(now, Duration.ofDays(1)))

        assertThat(source.listedDays).doesNotContain(day("2026-11-09"))
        assertThat(dayResults(BillingMetrics.DAY_EXPIRED)).isEqualTo(expired + 1)
        assertThat(recordedDays()).doesNotContain(day("2026-11-09"))

        // 11-10 은 첫 수집에서 다 읽었다 — 밀려나도 놓침이 아니다
        collect(Clock.offset(now, Duration.ofDays(2)))
        assertThat(dayResults(BillingMetrics.DAY_EXPIRED)).isEqualTo(expired + 1)
        assertThat(recordedDays()).doesNotContain(day("2026-11-10"))
    }

    @Test
    fun `모든 날을 다 읽은 수집만 마지막 수집 성공 시각을 옮기고 덜 읽은 날이 있으면 그대로 둔다`() {
        payment()
        val first = at("2026-11-12T05:00:00+09:00")
        val second = at("2026-11-13T05:00:00+09:00")

        collect(first)
        assertThat(lastCollection()).isEqualTo(first.instant().epochSecond.toDouble())

        source.nextResults[day("2026-11-12")] = TransactionDayResult.Incomplete("SERVER_ERROR")
        collect(second)
        assertThat(lastCollection()).isEqualTo(first.instant().epochSecond.toDouble())

        collect(second)
        assertThat(lastCollection()).isEqualTo(second.instant().epochSecond.toDouble())
    }

    @Test
    fun `다른 상점의 거래가 섞인 날은 저장하지 않고 덜 읽음으로 둔다`() {
        payment()
        val at = ScriptedTransactionSource.closedDay()
        val tx = source.add("k1", at, orderId = "order-none")
        source.nextResults[TransactionDays.of(at)] =
            TransactionDayResult.Complete(listOf(tx.copy(merchantId = "other-mid")))
        val incomplete = dayResults(BillingMetrics.DAY_INCOMPLETE)

        collect()

        assertThat(stagedKeys()).isEmpty()
        assertThat(dayResults(BillingMetrics.DAY_INCOMPLETE)).isEqualTo(incomplete + 1)
        assertThat(readAt(TransactionDays.of(at))).isNull()
    }

    @Test
    fun `같은 거래를 다시 읽어도 이미 분류·적용·격리한 행의 상태를 되돌리지 않는다`() {
        payment()
        // 우리 시도와 이어지지 않는 거래라 분류가 격리한다
        (1..2).forEach { source.add("k$it", ScriptedTransactionSource.closedDay(), orderId = "order-none-$it") }
        collect()
        tick()
        val classified = statuses()
        assertThat(classified.values).containsOnly("QUARANTINED")

        collect()
        tick()

        assertThat(statuses()).isEqualTo(classified)
    }

    @Test
    fun `결제 행이 없거나 어댑터가 다른 상점이면 묻지 않고 읽은 날이 없어 성공 시각을 옮기지 않는다`() {
        val now = at("2026-11-20T05:00:00+09:00")
        source.add("k1", ScriptedTransactionSource.closedDay())
        assertThat(collect(now)).isZero()
        assertThat(source.listRequests.get()).isZero()
        assertThat(lastCollection()).isNotEqualTo(now.instant().epochSecond.toDouble())

        // 결제 행은 있지만 어댑터의 자격증명이 다른 상점이다(옛 상점 등)
        payment(ProviderScope(BillingProvider.FAKE, BillingMode.TEST, "old-mid"))
        val skipped = skipLines { assertThat(collect(now)).isZero() }
        assertThat(source.listRequests.get()).isZero()
        assertThat(skipped).containsExactly("거래 수집 건너뜀: provider=FAKE, mode=TEST, reason=SCOPE_MISMATCH")
        assertThat(lastCollection()).isNotEqualTo(now.instant().epochSecond.toDouble())
    }

    @Test
    fun `거래 목록 포트가 없는 상점은 건너뜀으로 남기고 그 상점만 있으면 성공 시각을 옮기지 않으며 읽은 상점이 다 읽으면 옮긴다`() {
        val now = at("2026-11-21T05:00:00+09:00")
        // 시험 문맥에는 나이스페이 거래 목록 어댑터가 없다(운영에서 BILLING_NICEPAY_TRANSACTION_LIST=false 와 같다)
        payment(ProviderScope(BillingProvider.NICEPAY, BillingMode.LIVE, "nicepay-mid"))
        val incomplete = dayResults(BillingMetrics.DAY_INCOMPLETE)

        val skipped = skipLines { collect(now) }

        assertThat(skipped).containsExactly("거래 수집 건너뜀: provider=NICEPAY, mode=LIVE, reason=NO_LIST_PORT")
        assertThat(lastCollection()).isNotEqualTo(now.instant().epochSecond.toDouble())
        assertThat(recordedDays()).isEmpty()
        assertThat(dayResults(BillingMetrics.DAY_INCOMPLETE)).isEqualTo(incomplete)

        // 읽을 수 있는 상점이 함께 있으면 그 상점이 모든 날을 다 읽은 것으로 성공이다
        payment()
        collect(now)
        assertThat(lastCollection()).isEqualTo(now.instant().epochSecond.toDouble())
    }

    private fun payment(scope: ProviderScope = ScriptedBillingProvider.SCOPE) {
        val root = billing.root(scope = scope)
        billing.attempt(billing.cycle(root), billing.method(root))
    }

    /** 승인 응답을 잃어 결과 불명인 첫 구매(PG 에는 승인이 있다). */
    private fun unknownPurchase(): PaymentAttempt {
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(scenario.team())
        runBillingTickService()
        val attempt = requireNotNull(
            jdbcTemplate.queryForObject("SELECT id FROM billing_payment_attempts", String::class.java),
        )
        assertThat(
            jdbcTemplate.queryForObject("SELECT status FROM billing_payment_attempts", String::class.java),
        ).isEqualTo("UNKNOWN")
        return requireNotNull(attempts.findById(attempt))
    }

    /** 수집이 남긴 `거래 수집 건너뜀` WARN 줄. */
    private fun skipLines(block: () -> Unit): List<String> {
        val logger = LoggerFactory.getLogger(CollectTransactionsService::class.java) as LogbackLogger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            block()
        } finally {
            logger.detachAppender(appender)
        }
        return appender.list.filter { it.level == Level.WARN && it.message.startsWith("거래 수집 건너뜀") }
            .map { it.formattedMessage }
    }

    private fun at(iso: String): Clock = Clock.fixed(OffsetDateTime.parse(iso).toInstant(), ZoneOffset.UTC)

    private fun day(iso: String): LocalDate = LocalDate.parse(iso)

    private fun lastCollection(): Double? =
        Metrics.globalRegistry.find(BillingMetrics.COLLECTION_LAST_SUCCESS).gauge()?.value()

    private fun dayResults(outcome: String): Double =
        Metrics.globalRegistry.counter(BillingMetrics.COLLECTION_DAY_RESULTS, "outcome", outcome).count()

    private fun readAt(day: LocalDate): Any? = jdbcTemplate.queryForList(
        "SELECT read_at FROM billing_transaction_collection_days WHERE day = ?",
        day,
    ).singleOrNull()?.get("read_at")

    private fun recordedDays(): List<LocalDate> = jdbcTemplate.queryForList(
        "SELECT day FROM billing_transaction_collection_days",
        java.sql.Date::class.java,
    ).mapNotNull { it?.toLocalDate() }

    private fun paidGrants(): Int = requireNotNull(
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM billing_entitlement_grants WHERE source_kind = 'PAID' AND status = 'ACTIVE'",
            Int::class.java,
        ),
    )

    private fun applyCode(key: String): String? = jdbcTemplate.queryForObject(
        "SELECT apply_code FROM billing_remote_transactions WHERE remote_record_key = ?",
        String::class.java,
        key,
    )

    private fun stagedKeys(): List<String> = jdbcTemplate.queryForList(
        "SELECT remote_record_key FROM billing_remote_transactions ORDER BY remote_record_key",
        String::class.java,
    ).filterNotNull()

    private fun statuses(): Map<String, String> = jdbcTemplate.queryForList(
        "SELECT remote_record_key, status FROM billing_remote_transactions",
    ).associate { it["remote_record_key"] as String to it["status"] as String }
}
