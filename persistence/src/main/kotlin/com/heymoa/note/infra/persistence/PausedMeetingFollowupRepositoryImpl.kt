package com.heymoa.note.infra.persistence

import com.heymoa.note.application.PausedMeetingFollowupRepository
import com.heymoa.note.application.dto.FollowupBacklog
import com.heymoa.note.application.dto.NewPausedMeetingFollowup
import com.heymoa.note.application.dto.PauseResumeGap
import com.heymoa.note.application.dto.PausedMeetingCandidate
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
                   (select count(*) from transcript_segments t where t.note_id = n.id) as utterance_count,
                   exists (select 1 from workspace_members m
                           where m.workspace_id = p.workspace_id and m.user_id = n.meeting_started_by_user_id)
                     as starter_is_member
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
            starterIsMember = rs.getBoolean("starter_is_member"),
        )
    }

    /** 후보를 읽은 뒤 노트가 지워졌으면 FK 위반 대신 0행이다. */
    override fun insertIfAbsent(row: NewPausedMeetingFollowup, now: Instant): Int = jdbcTemplate.update(
        """
            insert into paused_meeting_followups (
                id, note_id, pause_session_id, paused_at, recipient_user_id,
                reminder_due_at, reminder_next_attempt_at, base_auto_end_due_at, auto_end_due_at, created_at, updated_at
            )
            select ?, ?, ?, ?::timestamptz, ?, ?::timestamptz, ?::timestamptz, ?::timestamptz, ?::timestamptz,
                   ?::timestamptz, ?::timestamptz
            where exists (select 1 from notes where id = ?)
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

    override fun reminderBacklog(now: Instant): FollowupBacklog = jdbcTemplate.queryForObject(
        """
            select count(*) as overdue, min(reminder_due_at) as oldest_due_at
            from paused_meeting_followups
            where closed_at is null and reminder_status = 'PENDING' and reminder_queued_at is null
              and reminder_next_attempt_at <= ?
        """.trimIndent(),
        { rs, _ -> FollowupBacklog(rs.getLong("overdue"), rs.getTimestamp("oldest_due_at")?.toInstant()) },
        Timestamp.from(now),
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

    private fun ResultSet.instant(column: String): Instant = getTimestamp(column).toInstant()
}
