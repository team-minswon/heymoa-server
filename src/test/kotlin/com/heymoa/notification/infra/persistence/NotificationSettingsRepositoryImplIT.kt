package com.heymoa.notification.infra.persistence

import com.heymoa.notification.application.NotificationSettingsRepository
import com.heymoa.notification.domain.NotificationChannel.EMAIL
import com.heymoa.notification.domain.NotificationChannel.WEB
import com.heymoa.notification.domain.NotificationKind.MEETING_AUTO_ENDED
import com.heymoa.notification.domain.NotificationKind.MEETING_PAUSED_REMINDER
import com.heymoa.notification.domain.NotificationKind.WORKSPACE_INVITATION
import com.heymoa.notification.domain.NotificationSettings
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class NotificationSettingsRepositoryImplIT(
    private val repository: NotificationSettingsRepository,
    private val fixtures: Fixtures,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    private fun newUserId() = requireNotNull(fixtures.user().id)

    private fun preferenceRows(userId: String) = jdbcTemplate.queryForObject(
        "select count(*) from notification_preferences where user_id = ?",
        Int::class.java,
        userId,
    )

    @Test
    fun `행이 없으면 정책 표의 기본값이고 읽어도 행을 만들지 않는다`() {
        val userId = newUserId()

        assertThat(repository.find(userId)).isEqualTo(NotificationSettings())
        assertThat(preferenceRows(userId)).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from notification_settings where user_id = ?",
                Int::class.java,
                userId,
            ),
        ).isZero()
    }

    // 종류를 더해도 백필하지 않는다 — 기존 사용자의 행은 그대로이고 행이 없는 종류는 기본값으로 읽는다.
    // 표에서 빠진(또는 아직 모르는) 이름의 행은 읽을 때 무시한다
    @Test
    fun `고른 종류만 행이 되고 정책 표에 없는 종류의 행은 무시한다`() {
        val userId = newUserId()
        repository.savePreference(userId, MEETING_PAUSED_REMINDER, EMAIL, false)
        jdbcTemplate.update(
            "insert into notification_preferences (user_id, type, channel, enabled) values (?, 'RETIRED_KIND', 'WEB', false)",
            userId,
        )

        val settings = repository.find(userId)

        assertThat(settings.choices).isEqualTo(mapOf((MEETING_PAUSED_REMINDER to EMAIL) to false))
        assertThat(settings.receives(MEETING_AUTO_ENDED, EMAIL)).isFalse()
        assertThat(settings.receives(WORKSPACE_INVITATION, WEB)).isTrue()
        assertThat(preferenceRows(userId)).isEqualTo(2)
    }

    @Test
    fun `같은 선택을 다시 쓰면 한 행에 마지막 값이 남는다`() {
        val userId = newUserId()

        repository.savePreference(userId, MEETING_PAUSED_REMINDER, EMAIL, false)
        repository.savePreference(userId, MEETING_PAUSED_REMINDER, EMAIL, false)
        repository.savePreference(userId, MEETING_PAUSED_REMINDER, EMAIL, true)

        assertThat(preferenceRows(userId)).isEqualTo(1)
        assertThat(repository.find(userId).choice(MEETING_PAUSED_REMINDER, EMAIL)).isTrue()
    }

    @Test
    fun `선택 알림 모두 끄기를 켰다 풀면 종류별 선택이 그대로 돌아온다`() {
        val userId = newUserId()
        repository.savePreference(userId, MEETING_PAUSED_REMINDER, EMAIL, false)
        val before = repository.find(userId)

        repository.saveMutes(userId, muteAll = true, muteEmail = true)
        val muted = repository.find(userId)
        repository.saveMutes(userId, muteAll = false, muteEmail = false)

        assertThat(muted.choices).isEqualTo(before.choices)
        assertThat(muted.receives(WORKSPACE_INVITATION, EMAIL)).isTrue()
        assertThat(repository.find(userId)).isEqualTo(before)
    }

    @Test
    fun `기본값으로 되돌리기는 두 번 해도 같고 필수 알림과 수신거부 무효화 번호는 그대로다`() {
        val userId = newUserId()
        repository.savePreference(userId, MEETING_PAUSED_REMINDER, EMAIL, false)
        repository.saveMutes(userId, muteAll = true, muteEmail = true)
        jdbcTemplate.update("update notification_settings set unsubscribe_token_version = 3 where user_id = ?", userId)

        repository.reset(userId)
        val once = repository.find(userId)
        repository.reset(userId)

        assertThat(once).isEqualTo(NotificationSettings(unsubscribeTokenVersion = 3))
        assertThat(repository.find(userId)).isEqualTo(once)
        assertThat(once.receives(WORKSPACE_INVITATION, WEB)).isTrue()
        assertThat(once.receives(WORKSPACE_INVITATION, EMAIL)).isTrue()
        assertThat(
            jdbcTemplate.queryForObject(
                "select unsubscribe_token_version from notification_settings where user_id = ?",
                Int::class.java,
                userId,
            ),
        ).isEqualTo(3)
    }
}
