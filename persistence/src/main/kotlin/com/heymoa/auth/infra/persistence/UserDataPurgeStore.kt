package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.UserDataPurgePort
import com.heymoa.auth.application.UserDataPurgePort.RetentionResult
import com.heymoa.shared.domain.SERVICE_ZONE
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

@Repository
class UserDataPurgeStore(private val entityManager: EntityManager) : UserDataPurgePort {
    override fun lockUnpurged(userId: String): Boolean = entityManager.createNativeQuery(
        "SELECT id FROM users WHERE id = :id AND deleted_at IS NOT NULL AND data_purged_at IS NULL FOR UPDATE",
        String::class.java,
    ).setParameter("id", userId).resultList.isNotEmpty()

    override fun purge(userId: String, now: Instant) {
        listOf(
            "DELETE FROM sessions WHERE user_id = :id",
            "DELETE FROM desktop_auth_flows WHERE user_id = :id",
            "DELETE FROM accounts WHERE user_id = :id",
            "DELETE FROM notifications WHERE user_id = :id",
            "DELETE FROM notification_preferences WHERE user_id = :id",
            "DELETE FROM notification_settings WHERE user_id = :id",
            "DELETE FROM marketing_consents WHERE user_id = :id",
            "DELETE FROM user_mail_daily_counters WHERE user_id = :id",
            "DELETE FROM tool_connections WHERE connected_by_user_id = :id",
        ).forEach { entityManager.createNativeQuery(it).setParameter("id", userId).executeUpdate() }
        entityManager.createNativeQuery("UPDATE users SET data_purged_at = :now WHERE id = :id")
            .setParameter("now", Timestamp.from(now)).setParameter("id", userId).executeUpdate()
    }

    override fun stalled(since: Instant): List<String> = entityManager.createNativeQuery(
        """
        SELECT u.id FROM users u
        WHERE u.deleted_at IS NOT NULL AND u.data_purged_at IS NULL AND u.deleted_at < :since
            AND NOT EXISTS (SELECT 1 FROM outbox_events o
                WHERE o.event_type = 'USER_DELETED' AND o.aggregate_id = u.id AND o.status = 'PENDING')
        ORDER BY u.deleted_at
        """.trimIndent(),
        String::class.java,
    ).setParameter("since", Timestamp.from(since)).resultList.map { it as String }

    override fun unpurgedCount(): Long = (
        entityManager.createNativeQuery(
            "SELECT count(*) FROM users WHERE deleted_at IS NOT NULL AND data_purged_at IS NULL",
        ).singleResult as Number
        ).toLong()

    override fun deleteExpiredRecords(loginBefore: Instant, deletedBefore: Instant): RetentionResult {
        fun delete(sql: String, at: Instant) =
            entityManager.createNativeQuery(sql).setParameter("at", Timestamp.from(at)).executeUpdate()
        return RetentionResult(
            loginRecords = delete("DELETE FROM login_records WHERE logged_in_at < :at", loginBefore),
            consents = delete(
                "DELETE FROM user_consents c USING users u WHERE c.user_id = u.id AND u.deleted_at < :at",
                deletedBefore,
            ),
            feedbacks = delete(
                "DELETE FROM feedbacks f USING users u WHERE f.user_id = u.id AND u.deleted_at < :at",
                deletedBefore,
            ),
            reasonDetails = entityManager.createNativeQuery(
                "UPDATE account_deletion_reasons SET detail = NULL WHERE detail IS NOT NULL AND deleted_on < :on",
            ).setParameter("on", deletedBefore.atZone(SERVICE_ZONE).toLocalDate()).executeUpdate(),
        )
    }
}
