package com.heymoa.auth.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint

@Entity
@Table(
    name = "accounts",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_accounts_provider_account_id",
            columnNames = ["provider", "account_id"],
        ),
    ],
)
class Account(
    @Column(nullable = false)
    val userId: String,
    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    val provider: AccountProvider,
    @Column(nullable = false)
    val accountId: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null
}
