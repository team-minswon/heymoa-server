package com.heymoa.notification.infra.persistence

import com.heymoa.notification.application.NotificationSettingsRepository
import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.notification.domain.NotificationSettings
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository

/**
 * 설정 두 표는 엔티티 없이 `JdbcTemplate` 으로 읽고 쓴다. 쓰기는 모두 `INSERT … ON CONFLICT … DO UPDATE` 한 문장이라
 * 같은 요청이 두 번 와도(이중 클릭·재시도·수신거부 원클릭) 유니크 위반 없이 결과가 같다.
 */
@Repository
class NotificationSettingsRepositoryImpl(private val jdbcTemplate: JdbcTemplate) : NotificationSettingsRepository {
    override fun find(userId: String): NotificationSettings {
        val row = jdbcTemplate.query(
            "select mute_all, mute_email, unsubscribe_token_version from notification_settings where user_id = ?",
            { rs, _ ->
                NotificationSettings(
                    rs.getBoolean("mute_all"),
                    rs.getBoolean("mute_email"),
                    unsubscribeTokenVersion = rs.getInt("unsubscribe_token_version"),
                )
            },
            userId,
        ).firstOrNull() ?: NotificationSettings()
        val kinds = NotificationKind.entries.associateBy { it.name }
        val choices = jdbcTemplate.query(
            "select type, channel, enabled from notification_preferences where user_id = ?",
            { rs, _ ->
                kinds[rs.getString("type")]?.let { kind ->
                    (kind to NotificationChannel.valueOf(rs.getString("channel"))) to rs.getBoolean("enabled")
                }
            },
            userId,
        ).filterNotNull().toMap()
        return row.copy(choices = choices)
    }

    override fun saveMutes(userId: String, muteAll: Boolean, muteEmail: Boolean) {
        jdbcTemplate.update(
            "insert into notification_settings (user_id, mute_all, mute_email) values (?, ?, ?) " +
                "on conflict (user_id) do update set mute_all = excluded.mute_all, mute_email = excluded.mute_email",
            userId,
            muteAll,
            muteEmail,
        )
    }

    override fun savePreference(
        userId: String,
        kind: NotificationKind,
        channel: NotificationChannel,
        enabled: Boolean,
    ) {
        jdbcTemplate.update(
            "insert into notification_preferences (user_id, type, channel, enabled) values (?, ?, ?, ?) " +
                "on conflict (user_id, type, channel) do update set enabled = excluded.enabled",
            userId,
            kind.name,
            channel.name,
            enabled,
        )
    }

    override fun reset(userId: String) {
        jdbcTemplate.update("delete from notification_preferences where user_id = ?", userId)
        jdbcTemplate.update(
            "update notification_settings set mute_all = false, mute_email = false where user_id = ?",
            userId,
        )
    }
}
