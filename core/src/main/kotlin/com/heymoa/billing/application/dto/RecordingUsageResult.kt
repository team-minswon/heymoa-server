package com.heymoa.billing.application.dto

import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.UsagePeriodKind

data class RecordingUsageResult(
    val workspaceId: String,
    val enforced: Boolean,
    val kind: UsagePeriodKind? = null,
    val period: BillingPeriod? = null,
    val unlimited: Boolean? = null,
    val allowanceSamples: Long? = null,
    val usedSamples: Long? = null,
    val recordingInProgress: Boolean? = null,
    val remainingSamples: Long? = null,
)
