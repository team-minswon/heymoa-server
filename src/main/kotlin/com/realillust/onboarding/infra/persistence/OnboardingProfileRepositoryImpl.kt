package com.realillust.onboarding.infra.persistence

import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.domain.OnboardingProfile
import org.springframework.stereotype.Repository

@Repository
class OnboardingProfileRepositoryImpl(
    private val onboardingProfileJpaRepository: OnboardingProfileJpaRepository,
) : OnboardingProfileRepository {
    override fun save(profile: OnboardingProfile): OnboardingProfile =
        onboardingProfileJpaRepository.save(profile)

    override fun existsByUserId(userId: Long): Boolean =
        onboardingProfileJpaRepository.existsByUserId(userId)

    override fun existsCompletedByUserId(userId: Long): Boolean =
        onboardingProfileJpaRepository.existsByUserIdAndCompletedAtIsNotNull(userId)
}
