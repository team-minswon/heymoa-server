package com.realillust.user.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "users")
class User(
    @Column
    var name: String?,

    @Column(unique = true)
    var email: String?,

    @Column
    var emailVerifiedAt: Instant?,

    @Column
    var profileImageUrl: String?,
) : AuditableEntity() {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L

    fun updateProfile(
        name: String?,
        email: String?,
        emailVerifiedAt: Instant?,
        profileImageUrl: String?,
    ) {
        this.name = name
        this.email = email
        this.emailVerifiedAt = emailVerifiedAt
        this.profileImageUrl = profileImageUrl
    }
}
