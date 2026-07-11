package com.heymoa.auth.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "accounts")
class Account(
    @Column(nullable = false)
    val userId: Long,
    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    val provider: AccountProvider,
    @Column(nullable = false)
    val accountId: String,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L
}
