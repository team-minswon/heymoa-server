package com.heymoa.user.infra.persistence

import com.heymoa.user.application.AdminUserDao
import com.heymoa.user.application.dto.AdminUserProjection
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant

@Repository
class AdminUserDaoImpl(private val jdbc: NamedParameterJdbcTemplate) : AdminUserDao {
    override fun findPage(
        testWorkspaceIds: Set<String>,
        afterCreatedAt: Instant?,
        afterUserId: String?,
        limit: Int,
    ): List<AdminUserProjection> {
        val cursor = afterCreatedAt != null && afterUserId != null
        val params = mapOf(
            // 빈 IN () 은 SQL 오류라 어떤 TSID 와도 같지 않은 빈 문자열을 넣습니다
            "testIds" to testWorkspaceIds.ifEmpty { setOf("") },
            "afterCreatedAt" to afterCreatedAt?.let(Timestamp::from),
            "afterUserId" to afterUserId,
            "limit" to limit,
        )
        val where = if (cursor) "AND (u.created_at, u.id) < (:afterCreatedAt, :afterUserId)" else ""
        return jdbc.query("$SQL $where ORDER BY u.created_at DESC, u.id DESC LIMIT :limit", params) { rs, _ -> row(rs) }
    }

    private fun row(rs: ResultSet) = AdminUserProjection(
        userId = rs.getString("id"),
        name = rs.getString("name"),
        email = rs.getString("email"),
        language = rs.getString("language"),
        createdAt = rs.getTimestamp("created_at").toInstant(),
        firstRecordingAt = rs.getTimestamp("first_recording_at")?.toInstant(),
        lastLoginAt = rs.getTimestamp("last_login_at")?.toInstant(),
        lastActiveAt = rs.getTimestamp("last_active_at")?.toInstant(),
        meetingCount = rs.getLong("meeting_count"),
        lastMeetingAt = rs.getTimestamp("last_meeting_at")?.toInstant(),
        workspaceCount = rs.getLong("workspace_count"),
        teamRecorded = rs.getBoolean("team_recorded"),
        testWorkspaceMember = rs.getBoolean("test_workspace_member"),
        emailMuted = rs.getBoolean("email_muted"),
        onboardingMailSentAt = rs.getTimestamp("onboarding_mail_sent_at")?.toInstant(),
    )

    private companion object {
        val SQL = """
            SELECT u.id, u.name, u.email, u.language, u.created_at, u.first_recording_at,
                   COALESCE(ns.mute_email, FALSE) AS email_muted,
                   (SELECT count(*) FROM workspace_members m WHERE m.user_id = u.id) AS workspace_count,
                   EXISTS (SELECT 1 FROM workspace_members m
                             JOIN projects p ON p.workspace_id = m.workspace_id
                             JOIN notes n ON n.project_id = p.id
                            WHERE m.user_id = u.id AND n.meeting_started_at IS NOT NULL) AS team_recorded,
                   EXISTS (SELECT 1 FROM workspace_members m
                            WHERE m.user_id = u.id AND m.workspace_id IN (:testIds)) AS test_workspace_member,
                   (SELECT max(s.created_at) FROM sessions s WHERE s.user_id = u.id) AS last_login_at,
                   (SELECT max(s.updated_at) FROM sessions s WHERE s.user_id = u.id) AS last_active_at,
                   (SELECT count(*) FROM notes n
                     WHERE n.meeting_started_by_user_id = u.id AND n.meeting_started_at IS NOT NULL) AS meeting_count,
                   (SELECT max(n.meeting_started_at) FROM notes n WHERE n.meeting_started_by_user_id = u.id) AS last_meeting_at,
                   (SELECT o.sent_at FROM onboarding_mail_schedules o
                     WHERE o.user_id = u.id AND o.status = 'SENT') AS onboarding_mail_sent_at
              FROM users u
              LEFT JOIN notification_settings ns ON ns.user_id = u.id
             WHERE u.deleted_at IS NULL
        """.trimIndent()
    }
}
