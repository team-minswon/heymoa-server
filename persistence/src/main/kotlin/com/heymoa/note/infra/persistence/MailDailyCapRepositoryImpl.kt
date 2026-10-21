package com.heymoa.note.infra.persistence

import com.heymoa.note.application.MailDailyCapPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDate

/** 카운터 표는 엔티티가 없다. 예약이 조건부 UPSERT 한 문장이어야 상한이 원자적으로 지켜진다. */
@Repository
class MailDailyCapRepositoryImpl(private val jdbcTemplate: JdbcTemplate) : MailDailyCapPort {
    /** 같은 키의 동시 예약은 행 잠금에서 줄을 서고, 앞이 커밋한 뒤 뒤가 WHERE 를 다시 본다. 행이 안 돌아오면 상한이다. */
    override fun reserve(userId: String, capGroup: String, day: LocalDate, limit: Int): Boolean = jdbcTemplate.query(
        """
            insert into user_mail_daily_counters (user_id, cap_group, day, sent_count, updated_at)
            select ?, ?, ?, 1, now() where ? > 0
            on conflict (user_id, cap_group, day)
            do update set sent_count = user_mail_daily_counters.sent_count + 1, updated_at = now()
            where user_mail_daily_counters.sent_count < ?
            returning sent_count
        """.trimIndent(),
        { rs, _ -> rs.getInt(1) },
        userId,
        capGroup,
        day,
        limit,
        limit,
    ).isNotEmpty()

    override fun release(userId: String, capGroup: String, day: LocalDate) {
        jdbcTemplate.update(
            """
                update user_mail_daily_counters set sent_count = sent_count - 1, updated_at = now()
                where user_id = ? and cap_group = ? and day = ? and sent_count > 0
            """.trimIndent(),
            userId,
            capGroup,
            day,
        )
    }
}
