package com.heymoa.note.domain

import com.heymoa.shared.domain.SERVICE_ZONE
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 중지 회의 후속 기한의 영업일 계산 (PRO-67). [SERVICE_ZONE] 기준 월~금만 세고 공휴일은 세지 않는다.
 * 시각은 그대로 둔다 — 「금 22:30 의 1영업일 뒤」는 월 22:30 이다.
 */
object BusinessDays {
    fun isBusinessDay(date: LocalDate): Boolean = date.dayOfWeek != DayOfWeek.SATURDAY &&
        date.dayOfWeek != DayOfWeek.SUNDAY

    /**
     * [at] 에서 영업일 [days] 개를 지난 같은 시각. 음수면 앞으로 센다. 시작한 날 자체는 세지 않으므로 토요일의 1영업일 뒤는
     * 월요일, 일요일의 1영업일 뒤도 월요일이다.
     */
    fun plus(at: Instant, days: Int, zone: ZoneId = SERVICE_ZONE): Instant {
        val step = if (days >= 0) 1L else -1L
        var cursor = at.atZone(zone)
        var left = Math.abs(days)
        while (left > 0) {
            cursor = cursor.plusDays(step)
            if (isBusinessDay(cursor.toLocalDate())) left--
        }
        return cursor.toInstant()
    }

    /** [from] 뒤로 [to] 까지 다 지난 영업일 수. [to] 가 앞이면 0 이다. */
    fun between(from: Instant, to: Instant, zone: ZoneId = SERVICE_ZONE): Int {
        var count = 0
        while (!plus(from, count + 1, zone).isAfter(to)) count++
        return count
    }

    /** [at] 이 속한 날 다음의 첫 영업일 [time] 시각. 하루 상한을 넘은 메일은 이 시각으로 이월한다(금·토·일 → 월). */
    fun nextBusinessDayAt(at: Instant, time: LocalTime, zone: ZoneId = SERVICE_ZONE): Instant {
        var date = at.atZone(zone).toLocalDate().plusDays(1)
        while (!isBusinessDay(date)) date = date.plusDays(1)
        return date.atTime(time).atZone(zone).toInstant()
    }

    /**
     * 발송 허용 시간에 맞춘다. 영업일의 [start] 이상 [end] 미만이면 그대로, 밖이면 [at] 뒤의 첫 영업일 [fallback] 시각이다.
     * 09:00 은 안, 19:00 은 밖이다. 화 08:00 은 같은 날 10:00, 월 22:30 은 화 10:00, 일요일은 월 10:00 이다.
     */
    fun intoWindow(
        at: Instant,
        start: LocalTime,
        end: LocalTime,
        fallback: LocalTime,
        zone: ZoneId = SERVICE_ZONE,
    ): Instant {
        val local = at.atZone(zone)
        val time = local.toLocalTime()
        if (isBusinessDay(local.toLocalDate()) && !time.isBefore(start) && time.isBefore(end)) return at
        var candidate: ZonedDateTime = local.with(fallback)
        while (!candidate.isAfter(local) || !isBusinessDay(candidate.toLocalDate())) {
            candidate = candidate.plusDays(1).with(fallback)
        }
        return candidate.toInstant()
    }
}
