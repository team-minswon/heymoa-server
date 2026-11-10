package com.heymoa.onboardingmail.domain

import com.heymoa.note.domain.BusinessDays
import com.heymoa.shared.domain.SERVICE_ZONE
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * 첫 가입 안내 메일의 발송 시각(PRO-73). 가입 후 [delay] 이상 지난 첫 평일 [time] 이다 — 재방문을 부르는 메일이라 가입 시각과
 * 떨어져야 한다. 평일은 주말만 거르고 공휴일은 보지 않는다([BusinessDays]).
 *
 * 월 02:00 → 월 08:30, 월 05:00 → 화 08:30(6시간이 안 지나 하루 미룬다), 금 14:00 → 월 08:30.
 */
object OnboardingMailTiming {
    fun sendAt(signedUpAt: Instant, delay: Duration, time: LocalTime, zone: ZoneId = SERVICE_ZONE): Instant {
        val earliest = signedUpAt.plus(delay).atZone(zone)
        var at = earliest.toLocalDate().atTime(time).atZone(zone)
        if (at.isBefore(earliest)) at = at.plusDays(1)
        while (!BusinessDays.isBusinessDay(at.toLocalDate())) at = at.plusDays(1)
        return at.toInstant()
    }

    /**
     * 실제로 내보내도 되는 때인가 — 평일 [time] 이상 [time] + [window] 미만. 장애나 꺼짐 뒤에 밀린 메일이 토요일이나 한낮에 나가지 않고
     * 다음 평일 아침을 기다린다. 08:30 에 3시간이면 08:30 은 안, 11:30 은 밖이다.
     */
    fun inWindow(now: Instant, time: LocalTime, window: Duration, zone: ZoneId = SERVICE_ZONE): Boolean {
        val local = now.atZone(zone)
        if (!BusinessDays.isBusinessDay(local.toLocalDate())) return false
        val start = local.toLocalDate().atTime(time).atZone(zone).toInstant()
        return !now.isBefore(start) && now.isBefore(start.plus(window))
    }
}
