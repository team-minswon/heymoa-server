package com.heymoa.note.infra.persistence

import com.heymoa.note.application.FollowupRef
import com.heymoa.note.application.PausedMeetingFollowupRepository
import com.heymoa.note.application.dto.FollowupBacklog
import com.heymoa.note.application.dto.NewPausedMeetingFollowup
import com.heymoa.note.application.dto.PauseResumeGap
import com.heymoa.note.application.dto.PausedMeetingCandidate
import com.heymoa.note.domain.AutoEndStatus
import com.heymoa.note.domain.FollowupMail
import com.heymoa.note.domain.FollowupMailState
import com.heymoa.note.domain.FollowupMailStatus
import com.heymoa.note.domain.PausedMeetingFollowup
import com.heymoa.note.domain.PausedMeetingSessionState
import io.hypersistence.tsid.TSID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant

/**
 * 후속 행과 운영 플래그 표는 엔티티가 없다. 쓰기가 전부 조건부·`ON CONFLICT` 네이티브 문장이고, 읽기는 노트·세션·발화·멤버를
 * 한 번에 엮는 후보 쿼리라 `JdbcTemplate` 으로 둔다. 문장마다 자동 커밋이다 — 행 생성은 유일 키가, 닫기는 조건부 UPDATE 가
 * 여러 인스턴스의 동시 틱을 가른다.
 */
@Repository
class PausedMeetingFollowupRepositoryImpl(private val jdbcTemplate: JdbcTemplate) : PausedMeetingFollowupRepository {
    override fun findCandidates(): List<PausedMeetingCandidate> = jdbcTemplate.query(
        """
            select n.id as note_id, p.workspace_id, last.id as session_id, last.ended_at,
                   coalesce(last.started_by_user_id, n.meeting_started_by_user_id) as recipient_user_id,
                   (select count(*) from transcript_segments t where t.note_id = n.id) as utterance_count
            from notes n
            join projects p on p.id = n.project_id
            join lateral (
                select s.id, s.ended_at, s.started_by_user_id from transcription_sessions s
                where s.note_id = n.id and s.started_at is not null
                order by s.started_at desc, s.id desc
                limit 1
            ) last on true
            where n.meeting_status = 'PAUSED'
              and last.ended_at is not null
              and not exists (select 1 from transcription_sessions o
                              where o.note_id = n.id and o.status in ('READY', 'ACTIVE'))
              and not exists (select 1 from paused_meeting_followups f
                              where f.note_id = n.id and f.pause_session_id = last.id)
        """.trimIndent(),
    ) { rs, _ ->
        PausedMeetingCandidate(
            noteId = rs.getString("note_id"),
            workspaceId = rs.getString("workspace_id"),
            pauseSessionId = rs.getString("session_id"),
            pausedAt = rs.instant("ended_at"),
            recipientUserId = rs.getString("recipient_user_id"),
            utteranceCount = rs.getLong("utterance_count"),
        )
    }

    /**
     * 후보를 읽은 뒤 노트가 지워졌으면 FK 위반 대신 0행이다. 노트 행을 `FOR KEY SHARE` 로 잠가야 그렇다 — 잠그지 않은 exists 는
     * 커밋 전 삭제를 못 보고 통과하고, FK 검사만 삭제 커밋을 기다렸다가 실패한다(APP-1395). 잠그면 삭제 커밋을 기다린 뒤 다시 보아 0행이다.
     */
    override fun insertIfAbsent(row: NewPausedMeetingFollowup, now: Instant): Int = jdbcTemplate.update(
        """
            insert into paused_meeting_followups (
                id, note_id, pause_session_id, paused_at, recipient_user_id,
                reminder_due_at, reminder_next_attempt_at, base_auto_end_due_at, auto_end_due_at, created_at, updated_at
            )
            select ?, ?, ?, ?::timestamptz, ?, ?::timestamptz, ?::timestamptz, ?::timestamptz, ?::timestamptz,
                   ?::timestamptz, ?::timestamptz
            where exists (select 1 from notes where id = ? for key share)
            on conflict (note_id, pause_session_id) do nothing
        """.trimIndent(),
        TSID.Factory.getTsid().toString(),
        row.noteId,
        row.pauseSessionId,
        Timestamp.from(row.pausedAt),
        row.recipientUserId,
        Timestamp.from(row.reminderDueAt),
        Timestamp.from(row.reminderDueAt),
        Timestamp.from(row.baseAutoEndDueAt),
        Timestamp.from(row.baseAutoEndDueAt),
        Timestamp.from(now),
        Timestamp.from(now),
        row.noteId,
    )

    override fun closeSuperseded(now: Instant): Int = jdbcTemplate.update(
        """
            update paused_meeting_followups f
            set closed_at = ?, closed_reason = 'superseded', updated_at = ?
            where f.closed_at is null
              and exists (select 1 from transcription_sessions p
                          join transcription_sessions s on s.note_id = p.note_id
                          where p.id = f.pause_session_id and s.started_at > p.started_at)
        """.trimIndent(),
        Timestamp.from(now),
        Timestamp.from(now),
    )

    override fun reminderBacklog(now: Instant, queuedBefore: Instant): FollowupBacklog = jdbcTemplate.queryForObject(
        """
            select count(*) filter (where reminder_queued_at is null and reminder_next_attempt_at <= ?) as overdue,
                   min(reminder_due_at) filter (where reminder_queued_at is null and reminder_next_attempt_at <= ?)
                       as oldest_due_at,
                   count(*) filter (where reminder_queued_at < ?) as stale_queued
            from paused_meeting_followups
            where closed_at is null and reminder_status = 'PENDING'
        """.trimIndent(),
        { rs, _ ->
            FollowupBacklog(
                rs.getLong("overdue"),
                rs.getTimestamp("oldest_due_at")?.toInstant(),
                rs.getLong("stale_queued"),
            )
        },
        Timestamp.from(now),
        Timestamp.from(now),
        Timestamp.from(queuedBefore),
    )!!

    /** 회의가 끝난 노트의 마지막 녹음은 중지가 아니라 종료였을 수 있어 뺀다(근사). */
    override fun findPauseResumeGaps(since: Instant): List<PauseResumeGap> = jdbcTemplate.query(
        """
            select g.ended_at, g.next_started_at from (
                select s.ended_at, n.meeting_status,
                       lead(s.started_at) over (partition by s.note_id order by s.started_at, s.id) as next_started_at
                from transcription_sessions s
                join notes n on n.id = s.note_id
                where s.started_at is not null
            ) g
            where g.ended_at is not null and g.ended_at >= ?
              and not (g.next_started_at is null and g.meeting_status = 'ENDED')
        """.trimIndent(),
        { rs, _ -> PauseResumeGap(rs.instant("ended_at"), rs.getTimestamp("next_started_at")?.toInstant()) },
        Timestamp.from(since),
    )

    override fun findFlags(): Map<String, Pair<Boolean?, Instant?>> = jdbcTemplate.query(
        "select flag_key, enabled, value_at from followup_operational_flags",
    ) { rs, _ ->
        rs.getString("flag_key") to (rs.getObject("enabled") as Boolean? to rs.getTimestamp("value_at")?.toInstant())
    }.toMap()

    override fun insertEligibleSinceIfAbsent(eligibleSince: Instant, now: Instant): Int = jdbcTemplate.update(
        """
            insert into followup_operational_flags (flag_key, value_at, updated_at)
            values ('eligible_since', ?, ?)
            on conflict (flag_key) do nothing
        """.trimIndent(),
        Timestamp.from(eligibleSince),
        Timestamp.from(now),
    )

    override fun findDueMails(kind: FollowupMail, now: Instant, limit: Int): List<FollowupRef> = refs(
        if (kind == FollowupMail.REMINDER) {
            """
                select id, note_id from paused_meeting_followups
                where closed_at is null and reminder_status = 'PENDING' and reminder_queued_at is null
                  and reminder_next_attempt_at <= ?
                order by reminder_due_at, id limit ?
            """
        } else {
            """
                select id, note_id from paused_meeting_followups
                where closed_at is null and notice_status = 'PENDING' and notice_queued_at is null
                  and notice_next_attempt_at <= ?
                order by auto_ended_at, id limit ?
            """
        },
        Timestamp.from(now),
        limit,
    )

    override fun findStaleQueued(kind: FollowupMail, before: Instant, limit: Int): List<FollowupRef> {
        val prefix = if (kind == FollowupMail.REMINDER) "reminder" else "notice"
        return refs(
            """
                select id, note_id from paused_meeting_followups
                where closed_at is null and ${prefix}_status = 'PENDING' and ${prefix}_queued_at < ?
                order by ${prefix}_queued_at, id limit ?
            """,
            Timestamp.from(before),
            limit,
        )
    }

    override fun findDueAutoEnds(now: Instant, limit: Int): List<FollowupRef> = refs(
        """
            select id, note_id from paused_meeting_followups
            where closed_at is null and auto_end_status = 'PENDING' and reminder_status <> 'PENDING'
              and auto_end_due_at <= ?
            order by auto_end_due_at, id limit ?
        """,
        Timestamp.from(now),
        limit,
    )

    override fun findByIdForUpdate(id: String): PausedMeetingFollowup? = jdbcTemplate.query(
        "select * from paused_meeting_followups where id = ? for update",
        { rs, _ -> rs.followup() },
        id,
    ).firstOrNull()

    override fun findLatestByNoteId(noteId: String): PausedMeetingFollowup? = jdbcTemplate.query(
        "select * from paused_meeting_followups where note_id = ? order by paused_at desc, id desc limit 1",
        { rs, _ -> rs.followup() },
        noteId,
    ).firstOrNull()

    override fun update(row: PausedMeetingFollowup, now: Instant) {
        val notice = row.notice
        jdbcTemplate.update(
            """
                update paused_meeting_followups set
                    reminder_status = ?, reminder_reason = ?, reminder_defer_reason = ?, reminder_next_attempt_at = ?,
                    reminder_queued_at = ?, reminder_settled_at = ?,
                    auto_end_due_at = ?, auto_end_announced = ?, auto_end_status = ?, auto_end_reason = ?,
                    auto_end_grace_at = ?, auto_ended_at = ?,
                    notice_status = ?, notice_reason = ?, notice_next_attempt_at = ?, notice_queued_at = ?,
                    notice_settled_at = ?,
                    closed_at = ?, closed_reason = ?, updated_at = ?
                where id = ?
            """.trimIndent(),
            row.reminder.status.name,
            row.reminder.reason,
            row.reminder.deferReason,
            ts(row.reminder.nextAttemptAt),
            ts(row.reminder.queuedAt),
            ts(row.reminder.settledAt),
            ts(row.autoEndDueAt),
            row.autoEndAnnounced,
            row.autoEndStatus.name,
            row.autoEndReason,
            ts(row.autoEndGraceAt),
            ts(row.autoEndedAt),
            notice?.status?.name,
            notice?.reason,
            ts(notice?.nextAttemptAt),
            ts(notice?.queuedAt),
            ts(notice?.settledAt),
            ts(row.closedAt),
            row.closedReason,
            Timestamp.from(now),
            row.id,
        )
    }

    override fun sessionState(noteId: String, pauseSessionId: String): PausedMeetingSessionState =
        jdbcTemplate.queryForObject(
            """
                select
                    exists (select 1 from transcription_sessions o
                            where o.note_id = ? and o.status in ('READY', 'ACTIVE')) as has_open,
                    exists (select 1 from transcription_sessions p
                            join transcription_sessions s on s.note_id = p.note_id
                            where p.id = ? and s.started_at > p.started_at) as superseded,
                    (select max(created_at) from transcription_sessions where note_id = ?) as latest_created_at
            """.trimIndent(),
            { rs, _ ->
                PausedMeetingSessionState(
                    hasOpenSession = rs.getBoolean("has_open"),
                    superseded = rs.getBoolean("superseded"),
                    latestSessionCreatedAt = rs.getTimestamp("latest_created_at")?.toInstant(),
                )
            },
            noteId,
            pauseSessionId,
            noteId,
        )!!

    override fun countAutoEndedWithoutAnalysis(before: Instant): Long = jdbcTemplate.queryForObject(
        """
            select count(*) from paused_meeting_followups f
            where f.auto_end_status = 'ENDED' and f.auto_ended_at < ?
              and not exists (select 1 from meeting_analysis_requests r where r.note_id = f.note_id)
        """.trimIndent(),
        Long::class.java,
        Timestamp.from(before),
    )!!

    private fun refs(sql: String, vararg args: Any): List<FollowupRef> = jdbcTemplate.query(sql.trimIndent(), { rs, _ ->
        FollowupRef(rs.getString("id"), rs.getString("note_id"))
    }, *args)

    private fun ResultSet.followup() = PausedMeetingFollowup(
        id = getString("id"),
        noteId = getString("note_id"),
        pauseSessionId = getString("pause_session_id"),
        pausedAt = instant("paused_at"),
        recipientUserId = getString("recipient_user_id"),
        reminderDueAt = instant("reminder_due_at"),
        reminder = FollowupMailState(
            status = FollowupMailStatus.valueOf(getString("reminder_status")),
            reason = getString("reminder_reason"),
            deferReason = getString("reminder_defer_reason"),
            nextAttemptAt = instantOrNull("reminder_next_attempt_at"),
            queuedAt = instantOrNull("reminder_queued_at"),
            settledAt = instantOrNull("reminder_settled_at"),
        ),
        baseAutoEndDueAt = instant("base_auto_end_due_at"),
        autoEndDueAt = instant("auto_end_due_at"),
        autoEndAnnounced = getObject("auto_end_announced") as Boolean?,
        autoEndStatus = AutoEndStatus.valueOf(getString("auto_end_status")),
        autoEndReason = getString("auto_end_reason"),
        autoEndGraceAt = instantOrNull("auto_end_grace_at"),
        autoEndedAt = instantOrNull("auto_ended_at"),
        notice = getString("notice_status")?.let {
            FollowupMailState(
                status = FollowupMailStatus.valueOf(it),
                reason = getString("notice_reason"),
                deferReason = null,
                nextAttemptAt = instantOrNull("notice_next_attempt_at"),
                queuedAt = instantOrNull("notice_queued_at"),
                settledAt = instantOrNull("notice_settled_at"),
            )
        },
        closedAt = instantOrNull("closed_at"),
        closedReason = getString("closed_reason"),
        createdAt = instant("created_at"),
    )

    private fun ts(at: Instant?): Timestamp? = at?.let(Timestamp::from)

    private fun ResultSet.instantOrNull(column: String): Instant? = getTimestamp(column)?.toInstant()

    private fun ResultSet.instant(column: String): Instant = getTimestamp(column).toInstant()
}
