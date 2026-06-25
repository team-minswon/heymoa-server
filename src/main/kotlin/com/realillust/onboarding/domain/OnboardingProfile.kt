package com.realillust.onboarding.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "onboarding_profiles")
class OnboardingProfile(
    @Column(nullable = false, unique = true)
    val userId: Long,

    @Column(nullable = false, length = 80)
    val acquisitionSource: String,

    @Column(nullable = false, length = 80)
    val userType: String,

    @Column(nullable = false, length = 80)
    val primaryUseCase: String,

    @Column(nullable = false)
    val completedAt: Instant,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L
}
