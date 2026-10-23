package com.heymoa.user.infra.persistence

import com.heymoa.user.application.AccountDeletionReasonRepository
import com.heymoa.user.domain.AccountDeletionReasonCode
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

/** 덧붙이기만 하는 통계 표라 엔티티를 두지 않는다(PRO-69). */
@Repository
class AccountDeletionReasonStore(private val entityManager: EntityManager) : AccountDeletionReasonRepository {
    override fun record(code: AccountDeletionReasonCode?, detail: String?, deletedAt: Instant, daysSinceSignup: Int) {
        entityManager.createNativeQuery(
            "INSERT INTO account_deletion_reasons (reason_code, detail, deleted_at, days_since_signup) " +
                "VALUES (:code, :detail, :deletedAt, :days)",
        )
            .setParameter("code", code?.name)
            .setParameter("detail", detail)
            .setParameter("deletedAt", Timestamp.from(deletedAt))
            .setParameter("days", daysSinceSignup)
            .executeUpdate()
    }
}
