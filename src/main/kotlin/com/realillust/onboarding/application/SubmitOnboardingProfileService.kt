package com.realillust.onboarding.application

import com.realillust.onboarding.application.dto.OnboardingCompletionResult
import com.realillust.onboarding.application.dto.SubmitOnboardingProfileCommand
import com.realillust.onboarding.application.exception.OnboardingAlreadyCompletedException
import com.realillust.onboarding.domain.OnboardingProfile
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class SubmitOnboardingProfileService(private val onboardingProfileRepository: OnboardingProfileRepository) {

    @Transactional
    fun submitOnboardingProfile(command: SubmitOnboardingProfileCommand): OnboardingCompletionResult {
        if (onboardingProfileRepository.existsByUserId(command.userId)) {
            throw OnboardingAlreadyCompletedException("이미 온보딩 프로필이 존재합니다. userId=${command.userId}")
        }

        val acquisitionSource = command.acquisitionSource.trim()
        val userType = command.userType.trim()
        val primaryUseCase = command.primaryUseCase.trim()

        onboardingProfileRepository.save(
            OnboardingProfile(
                userId = command.userId,
                acquisitionSource = acquisitionSource,
                userType = userType,
                primaryUseCase = primaryUseCase,
                completedAt = Instant.now(),
            ),
        )

        log.info(
            "온보딩 프로필 완료 userId={} acquisitionSource={} userType={} primaryUseCase={}",
            command.userId,
            acquisitionSource,
            userType,
            primaryUseCase,
        )

        return OnboardingCompletionResult(onboardingCompleted = true)
    }

    companion object {
        private val log = LoggerFactory.getLogger(SubmitOnboardingProfileService::class.java)
    }
}
