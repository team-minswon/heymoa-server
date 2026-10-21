package com.heymoa.shared.infra

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 중지 회의 후속 스캔의 계측 (PRO-67). 레지스트리를 [Metrics.globalRegistry] 에서 잡는 이유는 [OutboxMetrics] 와 같다.
 *
 * 「스케줄러가 돌지 않는다」는 [SCAN_SINCE_SUCCESS] 가, 「돌고 있는데 처리하지 못한다」는 [REMINDER_OVERDUE_ROWS] 가 가른다.
 * 둘 다 있어야 경보가 둘을 구분한다. 라벨은 사유 코드뿐이고 노트·사용자 id 는 싣지 않는다.
 */
@Component
class MeetingFollowupMetrics(private val clock: Clock) {
    private val registry = Metrics.globalRegistry

    /** 기동 시각에서 시작한다 — 한 번도 돌지 않으면 그대로 나이가 자라 경보에 걸린다. */
    private val lastSuccessAt = AtomicReference(clock.instant())
    private val overdueRows = AtomicLong()
    private val oldestOverdueDueAt = AtomicReference<Instant?>(null)
    private val excluded = AtomicReference<Map<String, Long>>(emptyMap())
    private val dryRunCandidates = AtomicLong()
    private val dryRunUsers = AtomicLong()

    init {
        gauge(SCAN_SINCE_SUCCESS, "후속 스캔이 마지막으로 성공한 뒤 지난 초") {
            Duration.between(lastSuccessAt.get(), clock.instant()).toMillis() / 1000.0
        }
        gauge(REMINDER_OVERDUE_ROWS, "기한이 지났는데 접수되지 않은 열린 리마인더 행 수") { overdueRows.get().toDouble() }
        gauge(REMINDER_OLDEST_AGE, "기한이 지난 PENDING 리마인더 중 가장 오래 기다린 행의 나이(초)") {
            oldestOverdueDueAt.get()?.let { Duration.between(it, clock.instant()).toMillis() / 1000.0 } ?: 0.0
        }
        gauge(DRY_RUN_CANDIDATES, "시험 모드에서 행을 만들었을 후보 수") { dryRunCandidates.get().toDouble() }
        gauge(DRY_RUN_USERS, "시험 모드에서 리마인더를 받았을 사용자 수") { dryRunUsers.get().toDouble() }
        EXCLUDE_REASONS.forEach { reason ->
            registry.find(SCAN_EXCLUDED).tag("reason", reason).gauge()?.let(registry::remove)
            Gauge.builder(SCAN_EXCLUDED) { (excluded.get()[reason] ?: 0L).toDouble() }
                .tag("reason", reason)
                .description("마지막 틱에서 후보 조건을 채웠지만 행을 만들지 않은 중지 수")
                .register(registry)
        }
        // 첫 사건에서 계열이 태어나면 increase() 가 그 사건을 못 센다. 0 으로 미리 낸다 (APP-755)
        registry.counter(ROWS_CREATED).increment(0.0)
        CLOSE_REASONS.forEach { registry.counter(ROWS_CLOSED, "reason", it).increment(0.0) }
    }

    fun scanSucceeded(at: Instant) = lastSuccessAt.set(at)

    fun backlog(overdueCount: Long, oldestDueAt: Instant?) {
        overdueRows.set(overdueCount)
        oldestOverdueDueAt.set(oldestDueAt)
    }

    fun excluded(counts: Map<String, Long>) = excluded.set(counts.toMap())

    fun dryRun(candidates: Int, users: Int) {
        dryRunCandidates.set(candidates.toLong())
        dryRunUsers.set(users.toLong())
    }

    fun created(count: Int) {
        if (count > 0) registry.counter(ROWS_CREATED).increment(count.toDouble())
    }

    fun closed(reason: String, count: Int) {
        if (count > 0) registry.counter(ROWS_CLOSED, "reason", reason).increment(count.toDouble())
    }

    private fun gauge(name: String, description: String, value: () -> Double) {
        // 같은 이름의 게이지는 처음 것이 남는다. 검사처럼 빈이 다시 뜨면 앞 인스턴스의 값을 읽게 되니 갈아 끼운다
        registry.find(name).gauge()?.let(registry::remove)
        Gauge.builder(name, value).description(description).register(registry)
    }

    companion object {
        const val SCAN_SINCE_SUCCESS = "meeting_followup.scan.since_success_seconds"
        const val SCAN_EXCLUDED = "meeting_followup.scan.excluded"
        const val REMINDER_OVERDUE_ROWS = "meeting_followup.reminder.overdue.rows"
        const val REMINDER_OLDEST_AGE = "meeting_followup.reminder.pending.oldest_age_seconds"
        const val DRY_RUN_CANDIDATES = "meeting_followup.dry_run.candidates"
        const val DRY_RUN_USERS = "meeting_followup.dry_run.users"
        const val ROWS_CREATED = "meeting_followup.rows.created"
        const val ROWS_CLOSED = "meeting_followup.rows.closed"

        const val CLOSE_SUPERSEDED = "superseded"
        const val CLOSE_ENDED = "ended"
        private val CLOSE_REASONS = listOf(CLOSE_SUPERSEDED, CLOSE_ENDED)

        const val EXCLUDE_TEST_WORKSPACE = "test_workspace"
        const val EXCLUDE_OUTSIDE_ALLOWLIST = "outside_allowlist"
        const val EXCLUDE_LOW_UTTERANCES = "low_utterances"
        const val EXCLUDE_BEFORE_ELIGIBLE_SINCE = "before_eligible_since"
        private val EXCLUDE_REASONS = listOf(
            EXCLUDE_TEST_WORKSPACE,
            EXCLUDE_OUTSIDE_ALLOWLIST,
            EXCLUDE_LOW_UTTERANCES,
            EXCLUDE_BEFORE_ELIGIBLE_SINCE,
        )
    }
}
