package com.realillust.onboarding.presentation.dto

import com.realillust.onboarding.application.dto.SubmitOnboardingProfileCommand
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class SubmitOnboardingProfileRequest(
    @field:NotBlank
    @field:Size(max = 80)
    val acquisitionSource: String,

    @field:NotBlank
    @field:Size(max = 80)
    val userType: String,

    @field:NotBlank
    @field:Size(max = 80)
    val primaryUseCase: String,
) {
    fun toCommand(userId: Long): SubmitOnboardingProfileCommand =
        SubmitOnboardingProfileCommand(
            userId = userId,
            acquisitionSource = acquisitionSource,
            userType = userType,
            primaryUseCase = primaryUseCase,
        )
}
