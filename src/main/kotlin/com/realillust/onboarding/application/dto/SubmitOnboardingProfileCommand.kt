package com.realillust.onboarding.application.dto

data class SubmitOnboardingProfileCommand(
    val userId: Long,
    val acquisitionSource: String,
    val userType: String,
    val primaryUseCase: String,
)
