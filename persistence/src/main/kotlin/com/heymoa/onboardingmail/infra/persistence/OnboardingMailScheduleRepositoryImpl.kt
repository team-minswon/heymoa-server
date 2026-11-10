package com.heymoa.onboardingmail.infra.persistence

import com.heymoa.onboardingmail.application.OnboardingMailScheduleRepository
import com.heymoa.onboardingmail.application.OnboardingMailScheduleRepository.Row
import com.heymoa.onboardingmail.application.OnboardingMailScheduleRepository.SignedUp
import com.heymoa.onboardingmail.application.OnboardingMailScheduleRepository.Status
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

/** 엔티티 없이 `JdbcTemplate` 으로 읽고 쓴다. 상태를 바꾸는 쓰기는 부르는 쪽이 [lock] 으로 잡은 뒤에 한다. */
@Repository
class OnboardingMailScheduleRepositoryImpl(private val jdbcTemplate: JdbcTemplate) :
    OnboardingMailScheduleRepository {
    override fun usersMissingSchedule(since: Instant, limit: Int): List<SignedUp> = jdbcTemplate.query(
        "select u.id, u.created_at from users u " +
            "where u.created_at > ? and " +
            "not exists (select 1 from onboarding_mail_schedules s where s.user_id = u.id) " +
            "order by u.created_at limit ?",
        { rs, _ -> SignedUp(rs.getString("id"), rs.getTimestamp("created_at").toInstant()) },
        Timestamp.from(since),
        limit,
    )

    override fun insertIfAbsent(userId: String, sendAt: Instant) = jdbcTemplate.update(
        "insert into onboarding_mail_schedules (user_id, send_at) values (?, ?) on conflict (user_id) do nothing",
        userId,
        Timestamp.from(sendAt),
    ) == 1

    override fun dueUserIds(now: Instant, limit: Int): List<String> = ids(
        "select user_id from onboarding_mail_schedules where status = 'PENDING' and send_at <= ? " +
            "order by send_at limit ?",
        Timestamp.from(now),
        limit,
    )

    override fun staleUserIds(status: Status, before: Instant, limit: Int): List<String> {
        val column = when (status) {
            Status.QUEUED -> "queued_at"
            Status.SENDING -> "attempted_at"
            else -> error("표식이 없는 상태입니다: $status")
        }
        return ids(
            "select user_id from onboarding_mail_schedules where status = ? and $column < ? order by $column limit ?",
            status.name,
            Timestamp.from(before),
            limit,
        )
    }

    override fun lock(userId: String, skipLocked: Boolean): Row? = jdbcTemplate.query(
        "select user_id, status, queued_at from onboarding_mail_schedules where user_id = ? for update" +
            if (skipLocked) " skip locked" else "",
        { rs, _ ->
            Row(
                rs.getString("user_id"),
                Status.valueOf(rs.getString("status")),
                rs.getTimestamp("queued_at")?.toInstant(),
            )
        },
        userId,
    ).firstOrNull()

    override fun markQueued(userId: String, queuedAt: Instant) {
        update("set status = 'QUEUED', queued_at = ?", userId, Timestamp.from(queuedAt))
    }

    override fun markSending(userId: String, at: Instant) {
        update("set status = 'SENDING', attempted_at = ?", userId, Timestamp.from(at))
    }

    override fun markSent(userId: String, at: Instant) {
        update("set status = 'SENT', sent_at = ?", userId, Timestamp.from(at))
    }

    override fun close(userId: String, status: Status, reason: String) {
        update("set status = ?, skipped_reason = ?", userId, status.name, reason)
    }

    override fun requeue(userId: String) {
        update("set status = 'PENDING', queued_at = null", userId)
    }

    private fun ids(sql: String, vararg args: Any): List<String> =
        jdbcTemplate.queryForList(sql, String::class.java, *args).filterNotNull()

    private fun update(set: String, userId: String, vararg args: Any) {
        jdbcTemplate.update("update onboarding_mail_schedules $set where user_id = ?", *args, userId)
    }
}
