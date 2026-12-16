package com.heymoa.billing.application

import java.time.Duration

interface BillingAlarmMemoryPort {
    fun rememberIfDue(counts: BillingWatchCounts, repeatEvery: Duration): Boolean

    fun forget()
}
