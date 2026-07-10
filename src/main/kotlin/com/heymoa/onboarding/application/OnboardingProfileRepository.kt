package com.heymoa.onboarding.application

import com.heymoa.onboarding.domain.OnboardingProfile

interface OnboardingProfileRepository {
    fun save(profile: OnboardingProfile): OnboardingProfile
    fun existsByUserId(userId: Long): Boolean
    fun existsCompletedByUserId(userId: Long): Boolean
}
