package com.heymoa.onboardingmail.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration
import java.time.Instant
import java.time.LocalTime

@ConfigurationProperties("onboarding-mail")
data class OnboardingMailProperties(
    val enabled: Boolean = false,
    val since: Instant = Instant.parse("2026-11-09T15:35:30Z"),
    val delay: Duration = Duration.ofHours(6),
    val sendTime: LocalTime = LocalTime.of(8, 30),
    val sendWindow: Duration = Duration.ofHours(3),
    val intakePerTick: Int = 20,
    /** 큐 가시성 120초 × 3번 수신(그 뒤 DLQ)보다 넉넉히 길어야 정상 재배달 중인 메시지를 마감하지 않습니다. */
    val queueRetryDeadline: Duration = Duration.ofMinutes(15),
)
