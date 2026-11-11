package com.heymoa.billing.application

import com.heymoa.billing.application.exception.RecordingQuotaExceededException
import com.heymoa.billing.domain.UsagePeriodKind
import com.heymoa.note.domain.Note
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.TranscriptAudioObjectStore
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.TranscriptionSessionLifecycleHandler
import com.heymoa.transcription.application.dto.CompleteResult
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 녹음 사용량(APP-1562)을 실제 PostgreSQL 과 실제 전사 경로(시작·부착·봉인·완료·중단)로 본다. 단위는 16kHz 샘플이고, 오디오 오브젝트
 * 1_600_000 바이트가 800_000 샘플(50초)이다. 기간 귀속은 시계를 바꾸지 않고 포트에 시각을 넘겨 본다.
 */
class RecordingUsageHandlerIT(
    private val usage: RecordingUsagePort,
    private val getRecordingUsage: GetRecordingUsageService,
    private val start: StartTranscriptionSessionService,
    private val lifecycle: TranscriptionSessionLifecycleHandler,
    private val audioObjects: TranscriptAudioObjectStore,
    private val fixtures: Fixtures,
    private val enforced: EnforcedBillingWorkspaces,
    private val scenario: BillingScenario,
    private val runBillingTick: RunBillingTickService,
    private val pg: ScriptedBillingProvider,
    private val transactionTemplate: TransactionTemplate,
    private val transactionManager: PlatformTransactionManager,
    private val jdbcTemplate: JdbcTemplate,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @Test
    fun `같은 값으로 두 번 봉인해도 한 번만 세고, 더 큰 값으로 다시 봉인하면 차분만 더한다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)

        seal(sessionId)
        seal(sessionId)

        // 열린 세션의 봉인은 예약을 센 만큼만 줄인다
        assertThat(freePeriod(f)).isEqualTo(Usage(used = FIFTY_SECONDS, reserved = THIRTY_MINUTES - FIFTY_SECONDS))
        record(f, sessionId, objectSeq = 1, attach = false)
        seal(sessionId)
        assertThat(freePeriod(f))
            .isEqualTo(Usage(used = 2 * FIFTY_SECONDS, reserved = THIRTY_MINUTES - 2 * FIFTY_SECONDS))
        lifecycle.complete(sessionId, 1)
        assertThat(freePeriod(f)).isEqualTo(Usage(used = 2 * FIFTY_SECONDS, reserved = 0))
        assertThat(session(sessionId))
            .isEqualTo(SessionRow(counted = 2 * FIFTY_SECONDS, reserved = 0, status = "SETTLED"))
    }

    @Test
    fun `봉인 뒤 완료가 밀려나 재부착해 이어 녹음하는 동안 예약이 유지되고 세션이 닫힐 때 풀린다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)
        // stop 이 봉인했지만 그사이 다른 기기가 붙어 완료가 밀려났다
        seal(sessionId, epoch = 1)
        lifecycle.attach(f.userId, sessionId, null)
        assertThat(lifecycle.complete(sessionId, 1)).isEqualTo(CompleteResult.SUPERSEDED)

        assertThat(freePeriod(f)).isEqualTo(Usage(used = FIFTY_SECONDS, reserved = THIRTY_MINUTES - FIFTY_SECONDS))
        assertThat(session(sessionId).status).isEqualTo("RESERVED")

        record(f, sessionId, objectSeq = 1, attach = false)
        seal(sessionId, epoch = 2)
        assertThat(freePeriod(f))
            .isEqualTo(Usage(used = 2 * FIFTY_SECONDS, reserved = THIRTY_MINUTES - 2 * FIFTY_SECONDS))
        lifecycle.complete(sessionId, 2)
        assertThat(freePeriod(f)).isEqualTo(Usage(used = 2 * FIFTY_SECONDS, reserved = 0))
        assertThat(session(sessionId).status).isEqualTo("SETTLED")
    }

    /**
     * 두 시작이 실제로 잔고 행 잠금 뒤에 줄 선 것을 DB 로 확인한 뒤 풀어 준다(codex 리뷰 2회차 12번). 순차로 돌면 잠금 대기자가 둘이 안 돼
     * 검사가 먼저 실패한다.
     */
    @Test
    fun `한도 직전에 다른 노트 둘이 동시에 시작하면 잔여만큼만 예약되고 넘는 쪽은 거절되며 세션이 생기지 않는다`() {
        val f = enforcedNote()
        val other = fixtures.note(f.project)
        leaveRemaining(f, TEN_MINUTES)
        val periodId = requireNotNull(usage.prepare(f.workspaceId, clock.instant())).usagePeriodId
        val pool = Executors.newFixedThreadPool(2)

        val results = try {
            requireNotNull(
                transactionTemplate.execute {
                    jdbcTemplate.queryForList("select id from billing_usage_periods where id = ? for update", periodId)
                    val starts = listOf(pool.submit<String> { startOn(f) }, pool.submit<String> { startOn(f, other) })
                    awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate), count = 2)
                    starts
                },
            ).map { runCatching { it.get(10, TimeUnit.SECONDS) }.recoverCatching { e -> throw e.cause ?: e } }
        } finally {
            pool.shutdownNow()
        }

        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        assertThat(results.single { it.isFailure }.exceptionOrNull())
            .isInstanceOf(RecordingQuotaExceededException::class.java)
        val period = freePeriod(f)
        assertThat(period.reserved).isEqualTo(TEN_MINUTES)
        assertThat(period.reserved + period.used).isEqualTo(allowanceOf(f))
        assertThat(count("select count(*) from transcription_sessions")).isEqualTo(1)
        assertThat(count("select count(*) from billing_usage_sessions")).isEqualTo(1)
    }

    /**
     * codex 리뷰 2회차 6번. 준비는 노트 잠금 전이라 PAID 기간을 골랐는데, 노트 잠금을 기다리는 사이 PAID 가 회수됐다. 잠근 뒤 다시 확인해
     * 그 달 FREE 기간으로 준비부터 다시 하고 FREE 한도 안에서 예약한다.
     */
    @Test
    fun `노트 잠금을 기다리는 사이 PAID 가 끝나면 준비를 다시 해 FREE 기간에 예약한다`() {
        val f = enforcedNote()
        purchase(f)
        var started: String? = null

        commitBehind(
            transactionManager,
            held = { jdbcTemplate.queryForList("select id from notes where id = ? for update", f.noteId) },
            blocked = { started = startOn(f) },
            beforeCommit = {
                awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate))
                jdbcTemplate.update(
                    "update billing_entitlement_grants set status = 'REVOKED', revoked_at = now() " +
                        "where source_kind = 'PAID'",
                )
            },
        )

        assertThat(freePeriodAt(f, clock.instant())).isEqualTo(Usage(used = 0, reserved = THIRTY_MINUTES))
        assertThat(paidPeriod(f)).isEqualTo(Usage(used = 0, reserved = 0, unlimited = true))
        assertThat(session(requireNotNull(started)).status).isEqualTo("RESERVED")
    }

    @Test
    fun `잔여가 0 이면 시작을 거절하고, 정산으로 예약이 풀리면 다시 시작할 수 있다`() {
        val f = enforcedNote()
        val other = fixtures.note(f.project)
        leaveRemaining(f, TEN_MINUTES)
        val first = startOn(f)

        assertThatThrownBy { startOn(f, other) }.isInstanceOf(RecordingQuotaExceededException::class.java)
        assertThat(count("select count(*) from transcription_sessions where note_id = '${other.id}'")).isZero()

        record(f, first, objectSeq = 0)
        seal(first)
        lifecycle.complete(first, 1)

        startOn(f, other)
        assertThat(count("select count(*) from transcription_sessions where note_id = '${other.id}'")).isEqualTo(1)
        assertThat(freePeriod(f).reserved).isEqualTo(TEN_MINUTES - FIFTY_SECONDS)
    }

    @Test
    fun `밀려난 낮은 epoch 의 봉인은 기존 fencing 에 막혀 사용량을 바꾸지 않는다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)
        lifecycle.attach(f.userId, sessionId, null)

        seal(sessionId, epoch = 1)

        assertThat(freePeriod(f)).isEqualTo(Usage(used = 0, reserved = THIRTY_MINUTES))
        seal(sessionId, epoch = 2)
        assertThat(freePeriod(f)).isEqualTo(Usage(used = FIFTY_SECONDS, reserved = THIRTY_MINUTES - FIFTY_SECONDS))
    }

    @Test
    fun `10월 말에 시작한 세션은 11월에 봉인·재봉인돼도 10월 기간에 귀속되고 11월 새 세션은 11월 기간이다`() {
        val f = enforcedNote()
        val october = requireNotNull(usage.prepare(f.workspaceId, Instant.parse("2026-10-31T14:50:00Z")))
        val lateSession = TSID.Factory.getTsid().toString()
        inTx { usage.reserve(lateSession, october) }

        val november = requireNotNull(usage.prepare(f.workspaceId, Instant.parse("2026-10-31T15:10:00Z")))
        inTx { usage.settle(lateSession, f.projectId, FIFTY_SECONDS, closed = true) }
        inTx { usage.settle(lateSession, f.projectId, 2 * FIFTY_SECONDS, closed = true) }
        val novemberSession = TSID.Factory.getTsid().toString()
        inTx { usage.reserve(novemberSession, november) }

        assertThat(november.usagePeriodId).isNotEqualTo(october.usagePeriodId)
        assertThat(periodById(october.usagePeriodId)).isEqualTo(Usage(used = 2 * FIFTY_SECONDS, reserved = 0))
        assertThat(periodById(november.usagePeriodId)).isEqualTo(Usage(used = 0, reserved = THIRTY_MINUTES))
        assertThat(
            jdbcTemplate.queryForList(
                "select g.source_key from $PERIODS order by g.starts_at",
                String::class.java,
            ),
        ).containsExactly("FREE:2026-10", "FREE:2026-11")
    }

    @Test
    fun `FREE 에서 시작한 세션의 늦은 정산은 FREE 기간이고, PAID 가 생긴 뒤 시작은 한도 없이 PAID 기간에 쌓인다`() {
        val f = enforcedNote()
        val freeSession = startOn(f)
        record(f, freeSession, objectSeq = 0)

        purchase(f)
        val paidNote = fixtures.note(f.project)
        val paidSession = startOn(f, paidNote)
        record(f, paidSession, objectSeq = 0, note = paidNote)
        seal(freeSession)
        seal(paidSession)
        lifecycle.complete(freeSession, 1)

        assertThat(freePeriod(f)).isEqualTo(Usage(used = FIFTY_SECONDS, reserved = 0))
        assertThat(paidPeriod(f)).isEqualTo(Usage(used = FIFTY_SECONDS, reserved = 0, unlimited = true))
        val view = getRecordingUsage(f.workspaceId, f.userId)
        assertThat(view.kind).isEqualTo(UsagePeriodKind.PAID)
        assertThat(view.unlimited).isTrue()
        assertThat(view.allowanceSamples).isNull()
        assertThat(view.remainingSamples).isNull()
        assertThat(view.usedSamples).isEqualTo(FIFTY_SECONDS)
    }

    @Test
    fun `PAID 기간은 사용량이 아무리 커도 시작을 거절하지 않고 정산은 계속 쌓인다`() {
        val f = enforcedNote()
        purchase(f)
        val first = startOn(f)
        jdbcTemplate.update("update billing_usage_periods set used_samples = 1000000000000")
        record(f, first, objectSeq = 0)
        seal(first)
        lifecycle.complete(first, 1)

        startOn(f)

        assertThat(paidPeriod(f).used).isEqualTo(1_000_000_000_000 + FIFTY_SECONDS)
        assertThat(paidPeriod(f).reserved).isZero()
    }

    @Test
    fun `PAID 지급이 회수되거나 끝나면 그 달 FREE 한도로 돌아가고 FREE 의 사용량에는 PAID 중 사용분이 없다`() {
        val f = enforcedNote()
        purchase(f)
        val paidSession = startOn(f)
        record(f, paidSession, objectSeq = 0)
        seal(paidSession)
        lifecycle.complete(paidSession, 1)
        val paidEnd = requireNotNull(
            jdbcTemplate.queryForObject(
                "select ends_at from billing_entitlement_grants where source_kind = 'PAID'",
                java.sql.Timestamp::class.java,
            ),
        ).toInstant()

        val afterEnd = requireNotNull(usage.prepare(f.workspaceId, paidEnd.plusSeconds(1)))
        assertThat(periodById(afterEnd.usagePeriodId)).isEqualTo(Usage(used = 0, reserved = 0))

        jdbcTemplate.update(
            "update billing_entitlement_grants set status = 'REVOKED', revoked_at = now() where source_kind = 'PAID'",
        )
        val freeSession = startOn(f)
        assertThat(freePeriodAt(f, clock.instant())).isEqualTo(Usage(used = 0, reserved = THIRTY_MINUTES))
        assertThat(paidPeriod(f).used).isEqualTo(FIFTY_SECONDS)
        assertThat(session(freeSession).status).isEqualTo("RESERVED")
    }

    @Test
    fun `노트를 지워도 사용 기록과 사용량은 그대로다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)
        seal(sessionId)

        jdbcTemplate.update("delete from notes where id = ?", f.noteId)

        assertThat(count("select count(*) from transcription_sessions")).isZero()
        assertThat(session(sessionId).counted).isEqualTo(FIFTY_SECONDS)
        assertThat(freePeriod(f).used).isEqualTo(FIFTY_SECONDS)
    }

    @Test
    fun `집행 대상이 아닌 공간은 시작·봉인·완료를 해도 사용량 표와 결제 root 에 행이 없다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)
        seal(sessionId)
        lifecycle.complete(sessionId, 1)

        assertThat(count("select count(*) from billing_usage_sessions")).isZero()
        assertThat(count("select count(*) from billing_usage_periods")).isZero()
        assertThat(count("select count(*) from billing_subscriptions")).isZero()
        assertThat(getRecordingUsage(f.workspaceId, f.userId).enforced).isFalse()
    }

    @Test
    fun `오디오 없이 닫힌 세션은 예약을 푼다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        assertThat(freePeriod(f).reserved).isEqualTo(THIRTY_MINUTES)

        lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)

        assertThat(freePeriod(f)).isEqualTo(Usage(used = 0, reserved = 0))
        assertThat(session(sessionId)).isEqualTo(SessionRow(counted = 0, reserved = 0, status = "RELEASED"))
    }

    @Test
    fun `실제 길이가 예약보다 길어도 정산하고 사용량은 실제 값이라 제공량을 넘을 수 있다`() {
        val f = enforcedNote()
        leaveRemaining(f, ONE_MINUTE)
        val sessionId = startOn(f)
        assertThat(freePeriod(f).reserved).isEqualTo(ONE_MINUTE)
        record(f, sessionId, objectSeq = 0)
        record(f, sessionId, objectSeq = 1, attach = false)

        seal(sessionId)

        val allowance = allowanceOf(f)
        assertThat(freePeriod(f)).isEqualTo(Usage(used = allowance - ONE_MINUTE + 2 * FIFTY_SECONDS, reserved = 0))
        assertThat(getRecordingUsage(f.workspaceId, f.userId).remainingSamples).isZero()
    }

    // ── 준비 ──────────────────────────────────────────────

    private fun enforcedNote(): MemberWithNote =
        fixtures.memberWithNote(WorkspaceMemberRole.ADMIN).also { enforced.enforce(it.workspaceId) }

    private fun startOn(f: MemberWithNote, note: Note = f.note): String =
        start(StartTranscriptionSessionCommand(f.userId, requireNotNull(note.id))).session.sessionId

    /** 처음이면 붙여 ACTIVE·epoch 1 로 만들고, 50초짜리 오브젝트를 하나 넣는다. */
    private fun record(
        f: MemberWithNote,
        sessionId: String,
        objectSeq: Int,
        attach: Boolean = true,
        note: Note = f.note,
    ) {
        if (attach) lifecycle.attach(f.userId, sessionId, null)
        audioObjects.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = sessionId,
                objectSeq = objectSeq,
                s3Key = "audio/${note.id}/$sessionId/$objectSeq.pcm",
                bytes = FIFTY_SECONDS * 2,
                checksum = "c",
                firstChunkSeq = objectSeq * 500,
                lastChunkSeq = objectSeq * 500 + 499,
                captureStartSamples = objectSeq * FIFTY_SECONDS,
                epoch = 1,
            ),
        )
    }

    private fun seal(sessionId: String, epoch: Int? = null) = lifecycle.sealAudio(
        sessionId,
        finalChunkSeq = null,
        durableThroughSeq = 0,
        captureSpanHint = 0,
        epoch = epoch,
        cause = SealCause.STOPPED,
    )

    /** 유료 구매를 끝까지(등록 → 인증 → complete → tick 승인) 돌려 PAID 지급을 만든다. */
    private fun purchase(f: MemberWithNote) {
        scenario.completed(BillingScenario.Team(f.workspaceId, f.workspace.name, listOf(f.userId), f.userId))
        runBillingTick()
        assertThat(count("select count(*) from billing_entitlement_grants where source_kind = 'PAID'")).isEqualTo(1)
    }

    /** 이번 달 FREE 기간을 만들고 잔여가 [remaining] 이 되게 사용량을 채운다. */
    private fun leaveRemaining(f: MemberWithNote, remaining: Long) {
        val target = requireNotNull(usage.prepare(f.workspaceId, clock.instant()))
        jdbcTemplate.update(
            "update billing_usage_periods set used_samples = allowance_samples - ? where id = ?",
            remaining,
            target.usagePeriodId,
        )
    }

    private fun <T> inTx(block: () -> T): T? = transactionTemplate.execute { block() }

    // ── 읽기 ──────────────────────────────────────────────

    data class Usage(val used: Long, val reserved: Long, val unlimited: Boolean = false)

    data class SessionRow(val counted: Long, val reserved: Long, val status: String)

    private fun freePeriod(f: MemberWithNote): Usage = periodOf(f, "FREE")

    private fun freePeriodAt(f: MemberWithNote, at: Instant): Usage = requireNotNull(
        jdbcTemplate.query(
            "select p.used_samples, p.reserved_samples, p.allowance_samples from $PERIODS " +
                "where s.workspace_id = ? and g.source_kind = 'FREE' and g.starts_at <= ? and g.ends_at > ?",
            { rs, _ -> Usage(rs.getLong(1), rs.getLong(2), rs.getObject(3) == null) },
            f.workspaceId,
            java.sql.Timestamp.from(at),
            java.sql.Timestamp.from(at),
        ).singleOrNull(),
    )

    private fun paidPeriod(f: MemberWithNote): Usage = periodOf(f, "PAID")

    private fun periodOf(f: MemberWithNote, kind: String): Usage = jdbcTemplate.query(
        "select p.used_samples, p.reserved_samples, p.allowance_samples from $PERIODS " +
            "where s.workspace_id = ? and g.source_kind = ?",
        { rs, _ -> Usage(rs.getLong(1), rs.getLong(2), rs.getObject(3) == null) },
        f.workspaceId,
        kind,
    ).single()

    private fun periodById(id: String): Usage = jdbcTemplate.query(
        "select used_samples, reserved_samples, allowance_samples from billing_usage_periods where id = ?",
        { rs, _ -> Usage(rs.getLong(1), rs.getLong(2), rs.getObject(3) == null) },
        id,
    ).single()

    private fun allowanceOf(f: MemberWithNote): Long = requireNotNull(
        jdbcTemplate.queryForObject(
            "select p.allowance_samples from $PERIODS where s.workspace_id = ? and g.source_kind = 'FREE'",
            Long::class.java,
            f.workspaceId,
        ),
    )

    private fun session(sessionId: String): SessionRow = jdbcTemplate.query(
        "select counted_samples, reserved_samples, status from billing_usage_sessions where session_id = ?",
        { rs, _ -> SessionRow(rs.getLong(1), rs.getLong(2), rs.getString(3)) },
        sessionId,
    ).single()

    private fun count(sql: String): Int = requireNotNull(jdbcTemplate.queryForObject(sql, Int::class.java))

    companion object {
        private const val PERIODS = "billing_usage_periods p join billing_entitlement_grants g on g.id = p.grant_id " +
            "join billing_subscriptions s on s.id = p.subscription_id"
        private const val PER_SECOND = 16_000L
        private const val FIFTY_SECONDS = 50 * PER_SECOND
        private const val ONE_MINUTE = 60 * PER_SECOND
        private const val TEN_MINUTES = 600 * PER_SECOND
        private const val THIRTY_MINUTES = 1_800 * PER_SECOND
    }
}
