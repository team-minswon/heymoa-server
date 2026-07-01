package com.realillust.onboarding.presentation.api.dto

import com.realillust.onboarding.application.dto.OnboardingCompletionResult

data class OnboardingCompletionResponse(val onboardingCompleted: Boolean)

fun OnboardingCompletionResult.toResponse(): OnboardingCompletionResponse =
    OnboardingCompletionResponse(onboardingCompleted = onboardingCompleted)
