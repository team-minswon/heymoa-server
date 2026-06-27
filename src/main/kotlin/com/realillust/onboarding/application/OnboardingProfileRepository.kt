package com.realillust.onboarding.application

import com.realillust.onboarding.domain.OnboardingProfile

interface OnboardingProfileRepository {
    fun save(profile: OnboardingProfile): OnboardingProfile
    fun existsByUserId(userId: Long): Boolean
    fun existsCompletedByUserId(userId: Long): Boolean
}
