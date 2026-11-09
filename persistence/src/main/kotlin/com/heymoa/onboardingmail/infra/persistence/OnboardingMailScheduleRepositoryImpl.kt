package com.heymoa.onboardingmail.infra.persistence

import com.heymoa.onboardingmail.application.OnboardingMailScheduleRepository
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

/** 엔티티 없이 `JdbcTemplate` 으로 읽고 쓴다. 쓰기는 한 문장이라 같은 요청이 두 번 와도 결과가 같다. */
@Repository
class OnboardingMailScheduleRepositoryImpl(private val jdbcTemplate: JdbcTemplate) :
    OnboardingMailScheduleRepository {
    override fun usersMissingSchedule(since: Instant, limit: Int) = jdbcTemplate.query(
        "select u.id, u.created_at from users u " +
            "where u.created_at > ? and " +
            "not exists (select 1 from onboarding_mail_schedules s where s.user_id = u.id) " +
            "order by u.created_at limit ?",
        { rs, _ ->
            OnboardingMailScheduleRepository.SignedUp(rs.getString("id"), rs.getTimestamp("created_at").toInstant())
        },
        Timestamp.from(since),
        limit,
    )

    override fun insertIfAbsent(userId: String, sendAt: Instant) = jdbcTemplate.update(
        "insert into onboarding_mail_schedules (user_id, send_at) values (?, ?) on conflict (user_id) do nothing",
        userId,
        Timestamp.from(sendAt),
    ) == 1

    override fun dueUserIds(now: Instant, limit: Int): List<String> = jdbcTemplate.queryForList(
        "select user_id from onboarding_mail_schedules where status = 'PENDING' and send_at <= ? " +
            "order by send_at limit ?",
        String::class.java,
        Timestamp.from(now),
        limit,
    ).filterNotNull()

    override fun lockPending(userId: String) = jdbcTemplate.queryForList(
        "select user_id from onboarding_mail_schedules where user_id = ? and status = 'PENDING' " +
            "for update skip locked",
        String::class.java,
        userId,
    ).isNotEmpty()

    override fun markSent(userId: String, at: Instant) {
        jdbcTemplate.update(
            "update onboarding_mail_schedules set status = 'SENT', sent_at = ? where user_id = ?",
            Timestamp.from(at),
            userId,
        )
    }

    override fun markSkipped(userId: String, reason: String) {
        jdbcTemplate.update(
            "update onboarding_mail_schedules set status = 'SKIPPED', skipped_reason = ? where user_id = ?",
            reason,
            userId,
        )
    }
}
