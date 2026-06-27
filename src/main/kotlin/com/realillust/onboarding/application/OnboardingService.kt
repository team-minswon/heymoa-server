package com.realillust.onboarding.application

import com.realillust.onboarding.application.dto.OnboardingCompletionResult
import com.realillust.onboarding.application.dto.SubmitOnboardingProfileCommand
import com.realillust.onboarding.application.exception.OnboardingAlreadyCompletedException
import com.realillust.onboarding.domain.OnboardingProfile
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class OnboardingService(private val onboardingProfileRepository: OnboardingProfileRepository) {

    @Transactional
    fun submitProfile(command: SubmitOnboardingProfileCommand): OnboardingCompletionResult {
        if (onboardingProfileRepository.existsByUserId(command.userId)) {
            throw OnboardingAlreadyCompletedException()
        }

        onboardingProfileRepository.save(
            OnboardingProfile(
                userId = command.userId,
                acquisitionSource = command.acquisitionSource.trim(),
                userType = command.userType.trim(),
                primaryUseCase = command.primaryUseCase.trim(),
                completedAt = Instant.now(),
            ),
        )

        return OnboardingCompletionResult(onboardingCompleted = true)
    }
}
