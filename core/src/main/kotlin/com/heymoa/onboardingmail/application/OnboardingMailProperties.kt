package com.heymoa.onboardingmail.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration
import java.time.Instant
import java.time.LocalTime

/**
 * 첫 가입 안내 메일 설정(PRO-73). 예약 행은 [enabled] 와 무관하게 만들고 **접수(아웃박스에 넣기)만** [enabled] 가 막는다 — 켜기 전에
 * 운영자가 `onboarding_mail_schedules` 를 보고 보내지 않을 사용자를 `CANCELLED` 로 바꿀 수 있어야 한다. 기본은 꺼짐이다.
 * [delay]·[sendTime]·[sendWindow] 는 근거 있는 측정값이 아니라 정한 값이다 — 열람·클릭을 본 뒤 바꾼다.
 */
@ConfigurationProperties("onboarding-mail")
data class OnboardingMailProperties(
    val enabled: Boolean = false,
    /** 이 시각 이후에 가입한 사용자만 대상이다(마지막 수동 발송 대상의 가입 시각, 2026-11-10 08:45 KST 수동 발송까지). */
    val since: Instant = Instant.parse("2026-11-09T15:35:30Z"),
    val delay: Duration = Duration.ofHours(6),
    /** 발송 시각(KST). */
    val sendTime: LocalTime = LocalTime.of(8, 30),
    /** [sendTime] 부터 이 시간 안에만 접수·발송한다. 밖이면 다음 평일 [sendTime] 을 기다린다. */
    val sendWindow: Duration = Duration.ofHours(3),
    /** 틱 하나가 접수하는 행 수 상한. */
    val intakePerTick: Int = 20,
    /**
     * 접수(QUEUED)나 시도(SENDING) 표식이 이만큼 지나도 끝나지 않은 행을 `FAILED` 로 마감한다. 큐 가시성 120초 × 3번 수신(그 뒤 DLQ)보다
     * 넉넉히 길어야 정상 재배달 중인 메시지를 마감하지 않는다(중지 회의 메일과 같은 값).
     */
    val queueRetryDeadline: Duration = Duration.ofMinutes(15),
)
