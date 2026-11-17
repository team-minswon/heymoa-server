package com.heymoa.note.domain

import com.heymoa.shared.domain.SERVICE_ZONE
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

object BusinessDays {
    fun isBusinessDay(date: LocalDate): Boolean = date.dayOfWeek != DayOfWeek.SATURDAY &&
        date.dayOfWeek != DayOfWeek.SUNDAY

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

    fun between(from: Instant, to: Instant, zone: ZoneId = SERVICE_ZONE): Int {
        var count = 0
        while (!plus(from, count + 1, zone).isAfter(to)) count++
        return count
    }

    fun nextBusinessDayAt(at: Instant, time: LocalTime, zone: ZoneId = SERVICE_ZONE): Instant {
        var date = at.atZone(zone).toLocalDate().plusDays(1)
        while (!isBusinessDay(date)) date = date.plusDays(1)
        return date.atTime(time).atZone(zone).toInstant()
    }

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
