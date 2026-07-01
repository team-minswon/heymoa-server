package com.realillust.onboarding.application

import com.realillust.onboarding.application.dto.SubmitOnboardingProfileCommand
import com.realillust.onboarding.application.exception.OnboardingAlreadyCompletedException
import com.realillust.onboarding.domain.OnboardingProfile
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify

class SubmitOnboardingProfileServiceTest :
    DescribeSpec({
        describe("온보딩 프로필 제출") {
            it("답변의 앞뒤 공백을 제거해서 저장한다") {
                val repository = mockk<OnboardingProfileRepository>()
                val service = SubmitOnboardingProfileService(repository)
                val savedProfile = slot<OnboardingProfile>()
                every { repository.existsByUserId(1L) } returns false
                every { repository.save(capture(savedProfile)) } answers { savedProfile.captured }

                val result = service.submitOnboardingProfile(
                    SubmitOnboardingProfileCommand(
                        userId = 1L,
                        acquisitionSource = " search ",
                        userType = " creator ",
                        primaryUseCase = " portfolio ",
                    ),
                )

                result.onboardingCompleted.shouldBeTrue()
                savedProfile.captured.userId shouldBe 1L
                savedProfile.captured.acquisitionSource shouldBe "search"
                savedProfile.captured.userType shouldBe "creator"
                savedProfile.captured.primaryUseCase shouldBe "portfolio"
                savedProfile.captured.completedAt shouldNotBe null
            }

            it("이미 프로필이 있으면 저장하지 않고 중복 완료 예외를 던진다") {
                val repository = mockk<OnboardingProfileRepository>()
                val service = SubmitOnboardingProfileService(repository)
                every { repository.existsByUserId(1L) } returns true

                shouldThrow<OnboardingAlreadyCompletedException> {
                    service.submitOnboardingProfile(
                        SubmitOnboardingProfileCommand(
                            userId = 1L,
                            acquisitionSource = "search",
                            userType = "creator",
                            primaryUseCase = "portfolio",
                        ),
                    )
                }

                verify(exactly = 0) {
                    repository.save(any())
                }
            }
        }
    })
