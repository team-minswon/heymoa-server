package com.heymoa.billing.domain

import java.time.Instant
import java.time.YearMonth

object FreeMonth {
    fun of(at: Instant): Pair<YearMonth, BillingPeriod> {
        val month = YearMonth.from(at.atZone(BillingAnchor.SEOUL))
        val start = month.atDay(1).atStartOfDay(BillingAnchor.SEOUL).toInstant()
        val end = month.plusMonths(1).atDay(1).atStartOfDay(BillingAnchor.SEOUL).toInstant()
        return month to BillingPeriod(start, end)
    }
}

enum class UsagePeriodKind { FREE, PAID }

fun EntitlementGrant.recordingAllowanceSamples(): Long? = recordingAllowanceMs?.let(RecordingSamples::ofMillis)

object RecordingSamples {
    const val SAMPLE_RATE = 16_000L
    private const val PER_MINUTE = SAMPLE_RATE * 60

    fun ofMillis(ms: Long): Long = ms * SAMPLE_RATE / 1_000

    fun floorMinutes(samples: Long): Long = samples / PER_MINUTE
}

class UsagePeriod private constructor(
    val id: String?,
    val subscriptionId: String,
    val grantId: String,
    val allowanceSamples: Long?,
    usedSamples: Long,
) {
    var usedSamples: Long = usedSamples
        private set

    init {
        require((allowanceSamples ?: 0) >= 0 && usedSamples >= 0)
    }

    val unlimited: Boolean get() = allowanceSamples == null

    val remainingSamples: Long?
        get() = allowanceSamples?.let { (it - usedSamples).coerceAtLeast(0) }

    val admitsNewRecording: Boolean get() = allowanceSamples == null || usedSamples < allowanceSamples

    fun add(countedDelta: Long) {
        require(countedDelta >= 0)
        usedSamples += countedDelta
    }

    companion object {
        fun open(subscriptionId: String, grantId: String, allowanceSamples: Long?): UsagePeriod =
            UsagePeriod(null, subscriptionId, grantId, allowanceSamples, 0)

        fun restore(
            id: String,
            subscriptionId: String,
            grantId: String,
            allowanceSamples: Long?,
            usedSamples: Long,
        ): UsagePeriod = UsagePeriod(id, subscriptionId, grantId, allowanceSamples, usedSamples)
    }
}

class UsageSession private constructor(
    val sessionId: String,
    val workspaceId: String,
    val usagePeriodId: String,
    countedSamples: Long,
    val createdAt: Instant?,
) {
    var countedSamples: Long = countedSamples
        private set

    init {
        require(countedSamples >= 0)
    }

    fun settle(audioSamples: Long): Long {
        require(audioSamples >= 0)
        val delta = (audioSamples - countedSamples).coerceAtLeast(0)
        countedSamples += delta
        return delta
    }

    companion object {
        fun open(sessionId: String, workspaceId: String, usagePeriodId: String): UsageSession =
            UsageSession(sessionId, workspaceId, usagePeriodId, 0, null)

        fun restore(
            sessionId: String,
            workspaceId: String,
            usagePeriodId: String,
            countedSamples: Long,
            createdAt: Instant,
        ): UsageSession = UsageSession(sessionId, workspaceId, usagePeriodId, countedSamples, createdAt)
    }
}
