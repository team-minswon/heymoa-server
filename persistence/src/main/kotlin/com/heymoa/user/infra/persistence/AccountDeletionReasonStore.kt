package com.heymoa.user.infra.persistence

import com.heymoa.user.application.AccountDeletionReasonRepository
import com.heymoa.user.domain.AccountDeletionReasonCode
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import java.time.LocalDate

@Repository
class AccountDeletionReasonStore(private val entityManager: EntityManager) : AccountDeletionReasonRepository {
    override fun record(code: AccountDeletionReasonCode?, detail: String?, deletedOn: LocalDate, daysSinceSignup: Int) {
        entityManager.createNativeQuery(
            "INSERT INTO account_deletion_reasons (reason_code, detail, deleted_on, days_since_signup) " +
                "VALUES (:code, :detail, :deletedOn, :days)",
        )
            .setParameter("code", code?.name)
            .setParameter("detail", detail)
            .setParameter("deletedOn", deletedOn)
            .setParameter("days", daysSinceSignup)
            .executeUpdate()
    }
}
