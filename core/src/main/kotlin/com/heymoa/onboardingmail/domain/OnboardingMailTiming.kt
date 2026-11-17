package com.heymoa.onboardingmail.domain

import com.heymoa.note.domain.BusinessDays
import com.heymoa.shared.domain.SERVICE_ZONE
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

object OnboardingMailTiming {
    fun sendAt(signedUpAt: Instant, delay: Duration, time: LocalTime, zone: ZoneId = SERVICE_ZONE): Instant {
        val earliest = signedUpAt.plus(delay).atZone(zone)
        var at = earliest.toLocalDate().atTime(time).atZone(zone)
        if (at.isBefore(earliest)) at = at.plusDays(1)
        while (!BusinessDays.isBusinessDay(at.toLocalDate())) at = at.plusDays(1)
        return at.toInstant()
    }

    fun inWindow(now: Instant, time: LocalTime, window: Duration, zone: ZoneId = SERVICE_ZONE): Boolean {
        val local = now.atZone(zone)
        if (!BusinessDays.isBusinessDay(local.toLocalDate())) return false
        val start = local.toLocalDate().atTime(time).atZone(zone).toInstant()
        return !now.isBefore(start) && now.isBefore(start.plus(window))
    }
}
