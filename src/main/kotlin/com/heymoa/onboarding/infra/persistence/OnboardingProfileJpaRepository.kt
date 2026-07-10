package com.heymoa.onboarding.infra.persistence

import com.heymoa.onboarding.domain.OnboardingProfile
import org.springframework.data.jpa.repository.JpaRepository

interface OnboardingProfileJpaRepository : JpaRepository<OnboardingProfile, Long> {
    fun existsByUserId(userId: Long): Boolean
    fun existsByUserIdAndCompletedAtIsNotNull(userId: Long): Boolean
}
