package com.realillust.user.infra.persistence

import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.domain.OnboardingProfile
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserDao
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class UserDaoTest(
    private val userRepository: UserRepository,
    private val onboardingProfileRepository: OnboardingProfileRepository,
    private val userDao: UserDao,
) : AbstractIntegrationTest() {

    @Test
    fun `온보딩 프로필이 없으면 내 정보의 온보딩 완료 상태가 아니다`() {
        val user = userRepository.save(
            User(
                name = "No Onboarding",
                email = "no-onboarding@example.com",
                emailVerified = true,
                image = null,
            ),
        )

        val result = userDao.findMeById(user.id)

        assertThat(result).isNotNull
        assertThat(result?.email).isEqualTo("no-onboarding@example.com")
        assertThat(result?.onboardingCompleted).isFalse()
    }

    @Test
    fun `완료된 온보딩 프로필이 있으면 내 정보의 온보딩 완료 상태다`() {
        val user = userRepository.save(
            User(
                name = "Completed Onboarding",
                email = "completed-onboarding@example.com",
                emailVerified = true,
                image = "https://example.com/me.png",
            ),
        )
        onboardingProfileRepository.save(
            OnboardingProfile(
                userId = user.id,
                acquisitionSource = "search",
                userType = "creator",
                primaryUseCase = "portfolio",
                completedAt = Instant.parse("2026-01-01T00:00:00Z"),
            ),
        )

        val result = userDao.findMeById(user.id)

        assertThat(result).isNotNull
        assertThat(result?.name).isEqualTo("Completed Onboarding")
        assertThat(result?.image).isEqualTo("https://example.com/me.png")
        assertThat(result?.onboardingCompleted).isTrue()
    }
}
