package com.realillust.onboarding.infra.persistence

import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.domain.OnboardingProfile
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class OnboardingProfileRepositoryTest(
    private val userRepository: UserRepository,
    private val onboardingProfileRepository: OnboardingProfileRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `완료된 온보딩 프로필 존재 여부를 조회한다`() {
        val user = userRepository.save(
            User(name = "Kim", email = "kim-onboarding@example.com", emailVerified = true, image = null),
        )

        assertThat(onboardingProfileRepository.existsCompletedByUserId(user.id)).isFalse()

        onboardingProfileRepository.save(
            OnboardingProfile(
                userId = user.id,
                acquisitionSource = "검색",
                userType = "개발자",
                primaryUseCase = "API 연동",
                completedAt = Instant.parse("2026-06-25T00:00:00Z"),
            ),
        )

        assertThat(onboardingProfileRepository.existsCompletedByUserId(user.id)).isTrue()
        assertThat(onboardingProfileRepository.existsByUserId(user.id)).isTrue()
    }
}
