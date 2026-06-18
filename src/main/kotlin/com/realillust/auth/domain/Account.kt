package com.realillust.auth.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "accounts")
class Account(
    @Id
    @Column(length = 36)
    val id: String = java.util.UUID.randomUUID().toString(),

    @Column(nullable = false, length = 36)
    var userId: String,

    @Column(nullable = false)
    var providerId: String,

    @Column(nullable = false)
    var accountId: String,
) : AuditableEntity()
