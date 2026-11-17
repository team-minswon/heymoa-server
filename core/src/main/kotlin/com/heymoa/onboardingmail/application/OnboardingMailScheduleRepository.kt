package com.heymoa.onboardingmail.application

import java.time.Instant

interface OnboardingMailScheduleRepository {
    fun usersMissingSchedule(since: Instant, limit: Int): List<SignedUp>

    fun insertIfAbsent(userId: String, sendAt: Instant): Boolean

    fun dueUserIds(now: Instant, limit: Int): List<String>

    fun staleUserIds(status: Status, before: Instant, limit: Int): List<String>

    fun lock(userId: String, skipLocked: Boolean = false): Row?

    fun markQueued(userId: String, queuedAt: Instant)

    fun markSending(userId: String, at: Instant)

    fun markSent(userId: String, at: Instant)

    fun close(userId: String, status: Status, reason: String)

    fun requeue(userId: String)

    enum class Status { PENDING, QUEUED, SENDING, SENT, SKIPPED, CANCELLED, FAILED }

    data class Row(val userId: String, val status: Status, val queuedAt: Instant?)

    data class SignedUp(val userId: String, val createdAt: Instant)
}
