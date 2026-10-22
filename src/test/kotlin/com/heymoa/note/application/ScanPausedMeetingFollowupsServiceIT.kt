package com.heymoa.note.application

import com.heymoa.note.application.dto.NewPausedMeetingFollowup
import com.heymoa.note.domain.BusinessDays
import com.heymoa.shared.application.TestTraffic
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.infra.MeetingFollowupMetrics
import com.heymoa.shared.infra.MeetingFollowupProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.log.LogCapture
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.workspace.application.WorkspaceMemberRepository
import io.micrometer.core.instrument.Metrics
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime

class ScanPausedMeetingFollowupsServiceIT(
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val repository: PausedMeetingFollowupRepository,
    private val properties: MeetingFollowupProperties,
    private val metrics: MeetingFollowupMetrics,
    private val jdbc: JdbcTemplate,
    private val requesters: ResolveMeetingAnalysisRequesterHandler,
    private val members: WorkspaceMemberRepository,
) : AbstractIntegrationTest() {
    // 목 14:00 KST. 처음 실제로 켜면 eligible_since 는 3영업일 전인 월 14:00 이다
    private val now = kst("2026-10-22T14:00")
    private val recently = kst("2026-10-21T15:00")

    @Test
    fun `후보 쿼리는 녹음 뒤 중지한 노트만 고른다`() {
        flag("reminder_produce", true)
        val userPaused = fixtures.memberWithNote().also { record(it, recently) }
        val watchdogPaused = fixtures.memberWithNote().also {
            record(it, recently, end = TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
        }
        val readyExpiredOnly = fixtures.memberWithNote().also { readyExpired(it, recently) }
        val openSession = fixtures.memberWithNote().also {
            record(it, recently)
            openReady(it)
        }
        val ended = fixtures.memberWithNote().also {
            record(it, recently)
            notes.save(note(it).apply { endMeeting(recently.plusSeconds(60)) })
        }
        fixtures.memberWithNote()
        val quiet = fixtures.memberWithNote().also { record(it, recently, utterances = 2) }

        val result = scan()

        assertThat(rows().map { it["note_id"] }).containsExactlyInAnyOrder(userPaused.noteId, watchdogPaused.noteId)
        assertThat(result.excluded).containsEntry(MeetingFollowupMetrics.EXCLUDE_LOW_UTTERANCES, 1L)
        listOf(readyExpiredOnly, openSession, ended, quiet).forEach { assertThat(rowsOf(it)).isEmpty() }
    }

    @Test
    fun `행에 중지 시각과 수신자와 기한을 한 번 계산해 둔다`() {
        flag("reminder_produce", true)
        val fixture = fixtures.memberWithNote()
        val sessionId = record(fixture, kst("2026-10-21T22:30"))

        scan()

        val row = rowsOf(fixture).single()
        assertThat(row["pause_session_id"]).isEqualTo(sessionId)
        assertThat(row["recipient_user_id"]).isEqualTo(fixture.userId)
        assertThat(instant(row["paused_at"])).isEqualTo(kst("2026-10-21T22:30"))
        // 수 22:30 + 1영업일 = 목 22:30, 허용 시간 밖이라 금 10:00
        assertThat(instant(row["reminder_due_at"])).isEqualTo(kst("2026-10-23T10:00"))
        assertThat(instant(row["reminder_next_attempt_at"])).isEqualTo(kst("2026-10-23T10:00"))
        assertThat(instant(row["base_auto_end_due_at"])).isEqualTo(kst("2026-10-26T22:30"))
        assertThat(row["reminder_status"]).isEqualTo("PENDING")
        assertThat(row["auto_end_status"]).isEqualTo("PENDING")
    }

    @Test
    fun `같은 중지를 두 번 스캔해도 행이 하나다`() {
        flag("reminder_produce", true)
        val fixture = fixtures.memberWithNote()
        record(fixture, recently)

        assertThat(scan().created).isEqualTo(1)
        assertThat(scan().created).isZero()

        assertThat(rowsOf(fixture)).hasSize(1)
    }

    @Test
    fun `재개하고 녹음한 뒤 다시 중지하면 새 행이 생기고 옛 행은 superseded 로 닫힌다`() {
        flag("reminder_produce", true)
        val fixture = fixtures.memberWithNote()
        val first = record(fixture, kst("2026-10-20T15:00"))
        scan()

        val second = record(fixture, recently)
        val result = scan()

        assertThat(result.superseded).isEqualTo(1)
        assertThat(result.created).isEqualTo(1)
        val byPause = rowsOf(fixture).associateBy { it["pause_session_id"] }
        assertThat(byPause.getValue(first)["closed_reason"]).isEqualTo("superseded")
        assertThat(byPause.getValue(second)["closed_at"]).isNull()
    }

    @Test
    fun `재개를 눌렀지만 READY 가 만료돼 다시 중지되면 같은 행이 그대로 유효하다`() {
        flag("reminder_produce", true)
        val fixture = fixtures.memberWithNote()
        val pause = record(fixture, kst("2026-10-20T15:00"))
        scan()

        readyExpired(fixture, recently)
        val result = scan()

        assertThat(result.created).isZero()
        assertThat(result.superseded).isZero()
        val row = rowsOf(fixture).single()
        assertThat(row["pause_session_id"]).isEqualTo(pause)
        assertThat(row["closed_at"]).isNull()
    }

    @Test
    fun `시험 모드에서는 행을 만들지 않고 eligible_since 도 쓰지 않는다`() {
        flag("reminder_produce", true)
        record(fixtures.memberWithNote(), recently)

        val result = scan(dryRun = true)

        assertThat(result.dryRun).isTrue()
        assertThat(result.eligible).isEqualTo(1)
        assertThat(rows()).isEmpty()
        assertThat(repository.findFlags()).doesNotContainKey("eligible_since")
    }

    @Test
    fun `eligible_since 보다 오래된 중지는 행을 만들지 않고 두 번째 켜기에 다시 쓰지 않는다`() {
        flag("reminder_produce", true)
        val old = fixtures.memberWithNote().also { record(it, kst("2026-10-16T15:00")) }
        val fresh = fixtures.memberWithNote().also { record(it, recently) }

        val first = scan()

        val eligibleSince = repository.findFlags().getValue("eligible_since").second
        assertThat(eligibleSince).isEqualTo(BusinessDays.plus(now, -3))
        assertThat(first.excluded).containsEntry(MeetingFollowupMetrics.EXCLUDE_BEFORE_ELIGIBLE_SINCE, 1L)
        assertThat(rowsOf(old)).isEmpty()
        assertThat(rowsOf(fresh)).hasSize(1)

        flag("reminder_produce", false)
        scan()
        flag("reminder_produce", true)
        scan(at = now.plus(Duration.ofDays(14)))

        assertThat(repository.findFlags().getValue("eligible_since").second).isEqualTo(eligibleSince)
        assertThat(rowsOf(old)).isEmpty()
    }

    @Test
    fun `플래그 표 값을 끄면 다음 틱에 멈추고 다시 켜면 이어서 만든다`() {
        flag("reminder_produce", false)
        val fixture = fixtures.memberWithNote().also { record(it, recently) }

        assertThat(scan().ran).isFalse()
        assertThat(rows()).isEmpty()

        flag("reminder_produce", true)

        assertThat(scan().created).isEqualTo(1)
        assertThat(rowsOf(fixture)).hasSize(1)
    }

    @Test
    fun `표에 행이 없으면 설정 기본값인 꺼짐을 따른다`() {
        record(fixtures.memberWithNote(), recently)

        assertThat(scan().ran).isFalse()
        assertThat(rows()).isEmpty()
    }

    @Test
    fun `시험 워크스페이스와 허용 목록 밖의 노트는 후보에서 뺀다`() {
        flag("reminder_produce", true)
        val testWorkspace = fixtures.memberWithNote().also { record(it, recently) }
        val outside = fixtures.memberWithNote().also { record(it, recently) }
        val allowed = fixtures.memberWithNote().also { record(it, recently) }

        val result = scan(
            testTraffic = TestTraffic(setOf(testWorkspace.workspaceId)),
            workspaces = setOf(testWorkspace.workspaceId, allowed.workspaceId),
        )

        assertThat(rows().map { it["note_id"] }).containsExactly(allowed.noteId)
        assertThat(result.excluded).containsEntry(MeetingFollowupMetrics.EXCLUDE_TEST_WORKSPACE, 1L)
            .containsEntry(MeetingFollowupMetrics.EXCLUDE_OUTSIDE_ALLOWLIST, 1L)
        assertThat(rowsOf(outside)).isEmpty()
    }

    @Test
    fun `노트를 지우면 후속 행도 지워진다`() {
        flag("reminder_produce", true)
        val fixture = fixtures.memberWithNote().also { record(it, recently) }
        scan()
        assertThat(rowsOf(fixture)).hasSize(1)

        jdbc.update("delete from notes where id = ?", fixture.noteId)

        assertThat(rowsOf(fixture)).isEmpty()
    }

    @Test
    fun `기한이 지났는데 접수되지 않은 행을 센다`() {
        flag("reminder_produce", true)
        record(fixtures.memberWithNote(), kst("2026-10-20T15:00"))
        scan()

        // 화 15:00 + 1영업일 = 수 15:00 이 기한이고 지금은 목 14:00 이다
        val backlog = repository.reminderBacklog(now, now.minus(properties.queueRetryDeadline))

        assertThat(backlog.overdueCount).isEqualTo(1)
        assertThat(backlog.oldestDueAt).isEqualTo(kst("2026-10-21T15:00"))
        assertThat(backlog.staleQueuedCount).isZero()
    }

    @Test
    fun `접수 표식이 재시도 기한보다 오래 남은 행을 따로 세고 소비가 꺼져 있어도 게이지에 낸다`() {
        flag("reminder_produce", true)
        val stale = fixtures.memberWithNote().also { record(it, kst("2026-10-20T15:00")) }
        val fresh = fixtures.memberWithNote().also { record(it, kst("2026-10-20T16:00")) }
        scan()
        queuedAt(stale, now.minus(properties.queueRetryDeadline).minusSeconds(60))
        queuedAt(fresh, now.minusSeconds(60))
        flag("reminder_produce", false)
        // 게이지는 전역 레지스트리에 마지막으로 만든 인스턴스 것이 남는다. 다른 컨텍스트의 빈이 갈아 끼웠을 수 있어 여기서 새로 만든다
        val own = MeetingFollowupMetrics(Clock.fixed(now, SERVICE_ZONE))

        scan(meters = own)

        assertThat(gauge(MeetingFollowupMetrics.REMINDER_STALE_QUEUED_ROWS)).isEqualTo(1.0)
        // 접수된 행은 「접수되지 않은 행」에서 빠진다 — 두 지표가 겹치지 않는다
        assertThat(gauge(MeetingFollowupMetrics.REMINDER_OVERDUE_ROWS)).isZero()
    }

    @Test
    fun `생성 중간에 실패해도 이미 커밋된 행은 지표와 요약에 남는다`() {
        flag("reminder_produce", true)
        repeat(2) { fixtures.memberWithNote().also { record(it, recently) } }
        var calls = 0
        val failingSecond = object : PausedMeetingFollowupRepository by repository {
            override fun insertIfAbsent(row: NewPausedMeetingFollowup, now: Instant): Int {
                check(++calls < 2) { "두 번째 삽입 실패" }
                return repository.insertIfAbsent(row, now)
            }
        }

        MeterCapture().use { meters ->
            LogCapture(ScanPausedMeetingFollowupsService::class).use { logs ->
                assertThatThrownBy { scan(repo = failingSecond) }.isInstanceOf(IllegalStateException::class.java)

                assertThat(rows()).hasSize(1)
                assertThat(meters.counter(MeetingFollowupMetrics.ROWS_CREATED)).isEqualTo(1.0)
                assertThat(logs.lines("중지 회의 후속 행 스캔 완료").single()).contains("createdCount=1")
            }
        }
    }

    @Test
    fun `시험 모드는 후보마다 요청자를 풀어도 해소 줄을 남기지 않는다`() {
        val leaver = fixtures.memberWithNote().also { record(it, recently) }
        members.delete(requireNotNull(members.findByWorkspaceIdAndUserId(leaver.workspaceId, leaver.userId)))

        LogCapture(ResolveMeetingAnalysisRequesterHandler::class).use { logs ->
            flag("reminder_produce", true)
            scan(dryRun = true)
            scan(dryRun = true)

            assertThat(logs.lines("회의 분석 요청자 해소 실패") + logs.lines("회의 분석 요청자 대체")).isEmpty()
        }
    }

    private fun scan(
        dryRun: Boolean = false,
        repo: PausedMeetingFollowupRepository = repository,
        meters: MeetingFollowupMetrics = metrics,
        at: Instant = now,
        testTraffic: TestTraffic = TestTraffic.NONE,
        workspaces: Set<String> = emptySet(),
    ) = ScanPausedMeetingFollowupsService(
        repo,
        FollowupFlagsHandler(repository, properties),
        properties.copy(dryRun = dryRun, workspaces = workspaces),
        meters,
        testTraffic,
        requesters,
        Clock.fixed(at, SERVICE_ZONE),
    )()

    /** 녹음을 한 번 하고 [pausedAt] 에 중지한다. 노트를 시작(재개)하고 세션을 열고 발화를 남긴다. 중지 세션 id 를 돌려준다. */
    private fun record(
        fixture: MemberWithNote,
        pausedAt: Instant,
        utterances: Int = properties.minUtterances,
        end: TranscriptionSessionEndReason? = null,
    ): String {
        notes.save(note(fixture).apply { startMeetingBy(fixture.userId) })
        val startedAt = pausedAt.minus(Duration.ofMinutes(10))
        val session = sessions.save(
            TranscriptionSession.create(fixture.noteId, fixture.userId, startedAt.plusSeconds(60))
                .apply { activate(startedAt, 0, 16_000, 1) },
        )
        val sessionId = requireNotNull(session.id)
        repeat(utterances) {
            segments.save(
                TranscriptSegment.create(
                    sessionId,
                    fixture.noteId,
                    segments.nextSequence(fixture.noteId),
                    "발언",
                    0,
                    500,
                ),
            )
        }
        sessions.save(session.apply { if (end == null) complete(pausedAt) else interrupt(end, pausedAt) })
        notes.save(note(fixture).apply { pauseMeeting() })
        return sessionId
    }

    /** 재개를 눌렀지만 마이크가 붙지 않아 READY 가 만료되고 다시 중지된다. */
    private fun readyExpired(fixture: MemberWithNote, at: Instant) {
        notes.save(note(fixture).apply { startMeetingBy(fixture.userId) })
        val session = sessions.save(TranscriptionSession.create(fixture.noteId, fixture.userId, at))
        sessions.save(session.apply { interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, at) })
        notes.save(note(fixture).apply { pauseMeeting() })
    }

    /** 노트는 중지 상태지만 READY 세션이 열려 있다(재개 시도 중). */
    private fun openReady(fixture: MemberWithNote) {
        sessions.save(TranscriptionSession.create(fixture.noteId, fixture.userId, now.plusSeconds(60)))
    }

    private fun note(fixture: MemberWithNote) = requireNotNull(notes.findById(fixture.noteId))

    private fun flag(key: String, enabled: Boolean) {
        jdbc.update(
            """
                insert into followup_operational_flags (flag_key, enabled, updated_at) values (?, ?, now())
                on conflict (flag_key) do update set enabled = excluded.enabled, updated_at = excluded.updated_at
            """.trimIndent(),
            key,
            enabled,
        )
    }

    private fun gauge(name: String): Double? = Metrics.globalRegistry.find(name).gauge()?.value()

    private fun rows() = jdbc.queryForList("select * from paused_meeting_followups")

    private fun queuedAt(fixture: MemberWithNote, at: Instant) = jdbc.update(
        "update paused_meeting_followups set reminder_queued_at = ? where note_id = ?",
        java.sql.Timestamp.from(at),
        fixture.noteId,
    )

    private fun rowsOf(fixture: MemberWithNote) =
        jdbc.queryForList("select * from paused_meeting_followups where note_id = ?", fixture.noteId)

    private fun instant(value: Any?): Instant = (value as java.sql.Timestamp).toInstant()

    private fun kst(text: String): Instant = LocalDateTime.parse(text).atZone(SERVICE_ZONE).toInstant()
}
