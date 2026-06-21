package com.realillust.user.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "users")
class User(
    @Column(nullable = false)
    var name: String,

    @Column(nullable = false, unique = true)
    var email: String,

    @Column(nullable = false)
    var emailVerified: Boolean = false,

    @Column
    var image: String?,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L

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
