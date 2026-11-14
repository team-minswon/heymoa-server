package com.heymoa.billing.application.dto

import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.UsagePeriodKind

/**
 * 공간의 이번 기간 녹음 사용량(APP-1562). 집행 대상이 아니면 [enforced]=false 와 나머지 null 이다. 단위는 16kHz 샘플이고, 무제한(PAID)이면
 * 제공량·잔여가 null 이다. 사용량(`usedSamples`)은 무제한이어도 센다. [recordingInProgress] 는 공간에 열린(READY·ACTIVE) 녹음이
 * 있는가다 — true 면 끝난 뒤 사용량에 반영될 녹음이 있다.
 */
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
