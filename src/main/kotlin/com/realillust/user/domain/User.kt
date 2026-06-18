package com.realillust.user.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "users")
class User(
    @Id
    @Column(length = 36)
    val id: String = java.util.UUID.randomUUID().toString(),

    @Column(nullable = false)
    var name: String,

    @Column(nullable = false, unique = true)
    var email: String,

    @Column(nullable = false)
    var emailVerified: Boolean = false,

    @Column
    var image: String?,
) : AuditableEntity() {

    fun updateProfile(
        name: String,
        email: String,
        emailVerified: Boolean,
        image: String?,
    ) {
        this.name = name
        this.email = email
        this.emailVerified = emailVerified
        this.image = image
    }
}
