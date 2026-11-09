package com.heymoa.onboardingmail.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration
import java.time.Instant
import java.time.LocalTime

/**
 * 첫 가입 안내 메일 설정(PRO-73). 예약 행은 [enabled] 와 무관하게 만들고 **보내는 것만** [enabled] 가 막는다 — 켜기 전에 운영자가
 * `onboarding_mail_schedules` 를 보고 보내지 않을 사용자를 `CANCELLED` 로 바꿀 수 있어야 한다. 기본은 꺼짐이다.
 * [delay]·[sendTime] 은 근거 있는 측정값이 아니라 정한 값이다 — 열람·클릭을 본 뒤 바꾼다.
 */
@ConfigurationProperties("onboarding-mail")
data class OnboardingMailProperties(
    val enabled: Boolean = false,
    /** 이 시각 이후에 가입한 사용자만 대상이다(마지막 수동 발송 대상의 가입 시각, 2026-11-10 08:45 KST 수동 발송까지). 이전 가입자는 행을 만들지 않는다. */
    val since: Instant = Instant.parse("2026-11-09T15:35:30Z"),
    val delay: Duration = Duration.ofHours(6),
    /** 발송 시각(KST). */
    val sendTime: LocalTime = LocalTime.of(8, 30),
    /** 틱 하나가 보내는 행 수 상한. 한 통씩 차례로 보내 SES 초당 한도를 넘지 않게 한다. */
    val batchSize: Int = 20,
)
