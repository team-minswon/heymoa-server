package com.heymoa.user.infra.persistence

import com.heymoa.notification.application.NotificationSettingsRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.application.AdminUserDao
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit

/** 운영자 사용자 목록의 항목별 값·탈퇴 제외·정렬·쪽 경계를 실제 DB 로 본다(APP-1615). 뜻은 재방문 메일 대상 쿼리와 같다. */
class AdminUserDaoImplIT(
    private val dao: AdminUserDao,
    private val fixtures: Fixtures,
    private val users: UserRepository,
    private val settings: NotificationSettingsRepository,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    private val base = Instant.parse("2026-11-01T00:00:00Z")

    private fun at(hours: Long) = base.plus(hours, ChronoUnit.HOURS)

    private fun signedUpAt(user: User, hours: Long): String = requireNotNull(user.id).also {
        jdbcTemplate.update("UPDATE users SET created_at = ? WHERE id = ?", Timestamp.from(at(hours)), it)
    }

    private fun loginSession(id: String, userId: String, createdHours: Long, updatedHours: Long) {
        jdbcTemplate.update(
            "INSERT INTO sessions (id, user_id, token, expires_at, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
            id,
            userId,
            "token-$userId-$createdHours",
            Timestamp.from(at(1000)),
            Timestamp.from(at(createdHours)),
            Timestamp.from(at(updatedHours)),
        )
    }

    private fun startedAt(noteId: String, hours: Long?) {
        jdbcTemplate.update(
            "UPDATE notes SET meeting_started_at = ? WHERE id = ?",
            hours?.let { Timestamp.from(at(it)) },
            noteId,
        )
    }

    @Test
    fun `항목마다 재방문 메일 대상 쿼리와 같은 뜻으로 채우고 탈퇴한 사용자는 뺀다`() {
        val member = signedUpAt(fixtures.user("멤버", "member@example.com"), 1)
        val starter = signedUpAt(fixtures.user("시작한 사람", "starter@example.com"), 2)
        val loner = signedUpAt(fixtures.user("혼자", "loner@example.com"), 3)
        val gone = signedUpAt(fixtures.user("탈퇴", "gone@example.com"), 4)
        jdbcTemplate.update("UPDATE users SET deleted_at = now() WHERE id = ?", gone)

        val testWorkspace = fixtures.workspace("시험 공간")
        val other = fixtures.workspace("다른 공간")
        fixtures.member(testWorkspace, requireNotNull(users.findById(member)))
        fixtures.member(other, requireNotNull(users.findById(member)))
        fixtures.member(other, requireNotNull(users.findById(starter)))
        val project = fixtures.project(other)
        startedAt(requireNotNull(fixtures.endedNote(project, starter).id), 10)
        startedAt(requireNotNull(fixtures.endedNote(project, starter).id), 20)
        // 시작 시각이 없는 회의는 세지 않는다
        startedAt(requireNotNull(fixtures.endedNote(project, starter).id), null)

        // 나중에 만든 세션보다 먼저 만든 세션이 더 늦게 쓰였다 — 로그인과 활동을 따로 센다
        loginSession("0SESSION00001", member, createdHours = 5, updatedHours = 30)
        loginSession("0SESSION00002", member, createdHours = 8, updatedHours = 9)
        settings.saveMutes(member, muteAll = false, muteEmail = true)
        jdbcTemplate.update(
            "INSERT INTO onboarding_mail_schedules (user_id, send_at, status, sent_at) VALUES (?, ?, 'SENT', ?)",
            member,
            Timestamp.from(at(6)),
            Timestamp.from(at(7)),
        )
        jdbcTemplate.update(
            "INSERT INTO onboarding_mail_schedules (user_id, send_at, status) VALUES (?, ?, 'PENDING')",
            starter,
            Timestamp.from(at(6)),
        )

        val rows = dao.findPage(setOf(requireNotNull(testWorkspace.id)), null, null, 10)

        assertThat(rows.map { it.userId }).containsExactly(loner, starter, member)
        val byId = rows.associateBy { it.userId }
        with(requireNotNull(byId[member])) {
            assertThat(name).isEqualTo("멤버")
            assertThat(email).isEqualTo("member@example.com")
            assertThat(createdAt).isEqualTo(at(1))
            assertThat(lastLoginAt).isEqualTo(at(8))
            assertThat(lastActiveAt).isEqualTo(at(30))
            assertThat(meetingCount).isZero()
            assertThat(lastMeetingAt).isNull()
            assertThat(workspaceCount).isEqualTo(2)
            assertThat(teamRecorded).isTrue()
            assertThat(testWorkspaceMember).isTrue()
            assertThat(emailMuted).isTrue()
            assertThat(onboardingMailSentAt).isEqualTo(at(7))
        }
        with(requireNotNull(byId[starter])) {
            assertThat(meetingCount).isEqualTo(2)
            assertThat(lastMeetingAt).isEqualTo(at(20))
            assertThat(workspaceCount).isEqualTo(1)
            assertThat(teamRecorded).isTrue()
            assertThat(testWorkspaceMember).isFalse()
            assertThat(emailMuted).isFalse()
            assertThat(onboardingMailSentAt).isNull()
            assertThat(lastLoginAt).isNull()
        }
        with(requireNotNull(byId[loner])) {
            assertThat(workspaceCount).isZero()
            assertThat(teamRecorded).isFalse()
            assertThat(testWorkspaceMember).isFalse()
            assertThat(meetingCount).isZero()
        }
    }

    @Test
    fun `가입 최신순으로 커서 뒤를 읽고 같은 시각은 id 로 가른다`() {
        val ids = (1..4).map { signedUpAt(fixtures.user(), if (it <= 2) 1 else it.toLong()) }
        val expected = ids.drop(2).reversed() + ids.take(2).sortedDescending()

        val first = dao.findPage(emptySet(), null, null, 2)
        val last = first.last()
        val second = dao.findPage(emptySet(), last.createdAt, last.userId, 2)
        val rest = dao.findPage(emptySet(), second.last().createdAt, second.last().userId, 2)

        assertThat(first.map { it.userId } + second.map { it.userId }).containsExactlyElementsOf(expected)
        assertThat(rest).isEmpty()
        // 시험 공간 목록이 비어도 질의가 깨지지 않고 아무도 시험 공간 소속이 아니다
        assertThat(first.none { it.testWorkspaceMember }).isTrue()
    }
}
