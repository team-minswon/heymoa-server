package com.realillust.onboarding.application

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.realillust.onboarding.application.dto.SubmitOnboardingProfileCommand
import com.realillust.onboarding.domain.OnboardingProfile
import io.kotest.matchers.collections.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory

class OnboardingServiceLoggingTest {

    @Test
    fun `logs onboarding completion event`() {
        val repository = mockk<OnboardingProfileRepository>()
        val savedProfile = slot<OnboardingProfile>()
        val service = OnboardingService(repository)

        every { repository.existsByUserId(1L) } returns false
        every { repository.save(capture(savedProfile)) } answers { savedProfile.captured }

        val formattedLogs = captureLogs(OnboardingService::class.java) {
            service.submitProfile(
                SubmitOnboardingProfileCommand(
                    userId = 1L,
                    acquisitionSource = " search ",
                    userType = " creator ",
                    primaryUseCase = " portfolio ",
                ),
            )
        }

        formattedLogs shouldContain
            "onboarding_profile_completed userId=1 acquisitionSource=search userType=creator primaryUseCase=portfolio"
    }

    private fun captureLogs(loggerClass: Class<*>, block: () -> Unit): List<String> {
        val logger = LoggerFactory.getLogger(loggerClass) as Logger
        val appender = ListAppender<ILoggingEvent>()
        appender.start()
        logger.addAppender(appender)
        try {
            block()
            return appender.list.map { it.formattedMessage }
        } finally {
            logger.detachAppender(appender)
            appender.stop()
        }
    }
}
