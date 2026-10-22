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
 * 접수한 뒤 소비되지 않는 행(큐·소비자가 멈춤)은 [REMINDER_STALE_QUEUED_ROWS] 가 센다 — 앞의 둘은 접수 전 행만 센다.
 * 둘 다 있어야 경보가 둘을 구분한다. 라벨은 사유 코드뿐이고 노트·사용자 id 는 싣지 않는다.
 */
@Component
class MeetingFollowupMetrics(private val clock: Clock) {
    private val registry = Metrics.globalRegistry

    /** 기동 시각에서 시작한다 — 한 번도 돌지 않으면 그대로 나이가 자라 경보에 걸린다. */
    private val lastSuccessAt = AtomicReference(clock.instant())
    private val overdueRows = AtomicLong()
    private val oldestOverdueDueAt = AtomicReference<Instant?>(null)
    private val staleQueuedRows = AtomicLong()
    private val excluded = AtomicReference<Map<String, Long>>(emptyMap())
    private val dryRunCandidates = AtomicLong()
    private val dryRunUsers = AtomicLong()
    private val autoEndUnrequested = AtomicLong()

    init {
        gauge(SCAN_SINCE_SUCCESS, "후속 스캔이 마지막으로 성공한 뒤 지난 초") {
            Duration.between(lastSuccessAt.get(), clock.instant()).toMillis() / 1000.0
        }
        gauge(REMINDER_OVERDUE_ROWS, "기한이 지났는데 접수되지 않은 열린 리마인더 행 수") { overdueRows.get().toDouble() }
        gauge(REMINDER_OLDEST_AGE, "기한이 지난 PENDING 리마인더 중 가장 오래 기다린 행의 나이(초)") {
            oldestOverdueDueAt.get()?.let { Duration.between(it, clock.instant()).toMillis() / 1000.0 } ?: 0.0
        }
        gauge(REMINDER_STALE_QUEUED_ROWS, "접수 표식이 재시도 기한보다 오래 남은 열린 리마인더 행 수(큐에 넣었는데 소비되지 않음)") {
            staleQueuedRows.get().toDouble()
        }
        gauge(DRY_RUN_CANDIDATES, "시험 모드에서 행을 만들었을 후보 수") { dryRunCandidates.get().toDouble() }
        gauge(DRY_RUN_USERS, "시험 모드에서 리마인더를 받았을 사용자 수") { dryRunUsers.get().toDouble() }
        gauge(AUTO_END_UNREQUESTED, "자동 종료한 지 정한 시간이 지났는데 분석 요청이 없는 노트 수") {
            autoEndUnrequested.get().toDouble()
        }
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
        MAIL_KINDS.forEach { kind ->
            registry.counter(MAIL_QUEUED, "kind", kind).increment(0.0)
            SKIP_REASONS.forEach { registry.counter(MAIL_SKIPPED, "kind", kind, "reason", it).increment(0.0) }
            DEFER_REASONS.forEach { registry.counter(MAIL_DEFERRED, "kind", kind, "reason", it).increment(0.0) }
            HOLD_REASONS.forEach { registry.counter(MAIL_HELD, "kind", kind, "reason", it).increment(0.0) }
            REJECT_REASONS.forEach { registry.counter(MAIL_REJECTED, "kind", kind, "reason", it).increment(0.0) }
        }
        registry.counter(AUTO_END_ENDED).increment(0.0)
        AUTO_END_SKIP_REASONS.forEach { registry.counter(AUTO_END_SKIPPED, "reason", it).increment(0.0) }
        HOLD_REASONS.forEach { registry.counter(AUTO_END_HELD, "reason", it).increment(0.0) }
    }

    fun scanSucceeded(at: Instant) = lastSuccessAt.set(at)

    fun backlog(overdueCount: Long, oldestDueAt: Instant?, staleQueuedCount: Long) {
        overdueRows.set(overdueCount)
        oldestOverdueDueAt.set(oldestDueAt)
        staleQueuedRows.set(staleQueuedCount)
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

    fun mailQueued(kind: String) = registry.counter(MAIL_QUEUED, "kind", kind).increment()

    fun mailSkipped(kind: String, reason: String) =
        registry.counter(MAIL_SKIPPED, "kind", kind, "reason", reason).increment()

    /** 이월 횟수. 이월은 건너뜀이 아니라 제품 사건을 만들지 않고 운영 지표로만 센다. */
    fun mailDeferred(kind: String, reason: String) =
        registry.counter(MAIL_DEFERRED, "kind", kind, "reason", reason).increment()

    fun mailHeld(kind: String, reason: String) = registry.counter(MAIL_HELD, "kind", kind, "reason", reason).increment()

    /** SES 거절. `request_or_content_rejected` 는 우리 쪽 결함이라 이 계열에 경보를 따로 둔다. */
    fun mailRejected(kind: String, reason: String) =
        registry.counter(MAIL_REJECTED, "kind", kind, "reason", reason).increment()

    fun autoEnded() = registry.counter(AUTO_END_ENDED).increment()

    fun autoEndSkipped(reason: String) = registry.counter(AUTO_END_SKIPPED, "reason", reason).increment()

    fun autoEndHeld(reason: String) = registry.counter(AUTO_END_HELD, "reason", reason).increment()

    fun autoEndUnrequested(count: Long) = autoEndUnrequested.set(count)

    private fun gauge(name: String, description: String, value: () -> Double) {
        // 같은 이름의 게이지는 처음 것이 남는다. 검사처럼 빈이 다시 뜨면 앞 인스턴스의 값을 읽게 되니 갈아 끼운다
        registry.find(name).gauge()?.let(registry::remove)
        Gauge.builder(name, value).description(description).register(registry)
    }

    companion object {
        const val SCAN_SINCE_SUCCESS = "meeting_followup.scan.since_success_seconds"
        const val SCAN_EXCLUDED = "meeting_followup.scan.excluded"
        const val REMINDER_OVERDUE_ROWS = "meeting_followup.reminder.overdue.rows"
        const val REMINDER_STALE_QUEUED_ROWS = "meeting_followup.reminder.queued.stale.rows"
        const val REMINDER_OLDEST_AGE = "meeting_followup.reminder.pending.oldest_age_seconds"
        const val DRY_RUN_CANDIDATES = "meeting_followup.dry_run.candidates"
        const val DRY_RUN_USERS = "meeting_followup.dry_run.users"
        const val ROWS_CREATED = "meeting_followup.rows.created"
        const val ROWS_CLOSED = "meeting_followup.rows.closed"

        const val MAIL_QUEUED = "meeting_followup.mail.queued"
        const val MAIL_SKIPPED = "meeting_followup.mail.skipped"
        const val MAIL_DEFERRED = "meeting_followup.mail.deferred"
        const val MAIL_HELD = "meeting_followup.mail.held"
        const val MAIL_REJECTED = "meeting_followup.mail.rejected"
        const val AUTO_END_ENDED = "meeting_followup.auto_end.ended"
        const val AUTO_END_SKIPPED = "meeting_followup.auto_end.skipped"
        const val AUTO_END_HELD = "meeting_followup.auto_end.held"
        const val AUTO_END_UNREQUESTED = "meeting_followup.auto_end.unrequested.rows"

        /** `MailKind` 이름. shared 는 도메인을 모르지만 MailKind 는 shared 에 있다 */
        private val MAIL_KINDS = listOf("PAUSED_MEETING_REMINDER", "MEETING_AUTO_END_NOTICE")

        const val SKIP_NO_RECIPIENT = "no_recipient"
        const val SKIP_NO_EMAIL = "no_email"
        const val SKIP_NOT_MEMBER = "not_member"
        const val SKIP_MUTED = "muted"
        const val SKIP_RECIPIENT_INVALID = "recipient_invalid"
        const val SKIP_DELIVERY_FAILED = "delivery_failed"
        private val SKIP_REASONS = listOf(
            SKIP_NO_RECIPIENT,
            SKIP_NO_EMAIL,
            SKIP_NOT_MEMBER,
            SKIP_MUTED,
            SKIP_RECIPIENT_INVALID,
            SKIP_DELIVERY_FAILED,
        )

        const val DEFER_OUTSIDE_WINDOW = "outside_window"
        const val DEFER_DAILY_CAP = "daily_cap"
        const val DEFER_FEATURE_OFF = "feature_off"
        private val DEFER_REASONS = listOf(DEFER_OUTSIDE_WINDOW, DEFER_DAILY_CAP, DEFER_FEATURE_OFF)

        const val HOLD_OPEN_SESSION = "open_session"
        const val HOLD_OUTSIDE_ALLOWLIST = "outside_allowlist"
        const val HOLD_FEATURE_OFF = "feature_off"
        const val HOLD_BEFORE_ELIGIBLE_SINCE = "before_eligible_since"
        private val HOLD_REASONS =
            listOf(HOLD_OPEN_SESSION, HOLD_OUTSIDE_ALLOWLIST, HOLD_FEATURE_OFF, HOLD_BEFORE_ELIGIBLE_SINCE)

        const val REJECT_RECIPIENT_INVALID = "recipient_invalid"
        const val REJECT_REQUEST_OR_CONTENT = "request_or_content_rejected"
        private val REJECT_REASONS = listOf(REJECT_RECIPIENT_INVALID, REJECT_REQUEST_OR_CONTENT)

        private val AUTO_END_SKIP_REASONS = listOf("not_announced", "no_analysis_requester")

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
