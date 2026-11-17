package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.LoginRecordRepository
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

@Repository
class LoginRecordStore(private val entityManager: EntityManager) : LoginRecordRepository {
    override fun record(userId: String, at: Instant) {
        entityManager.createNativeQuery("INSERT INTO login_records (user_id, logged_in_at) VALUES (:userId, :at)")
            .setParameter("userId", userId)
            .setParameter("at", Timestamp.from(at))
            .executeUpdate()
    }
}
