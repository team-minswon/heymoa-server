package com.heymoa.billing.application.dto

import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.UsagePeriodKind

/**
 * 공간의 이번 기간 녹음 사용량(APP-1562). 집행 대상이 아니면 [enforced]=false 와 나머지 null 이다. 단위는 16kHz 샘플이고, 무제한(PAID)이면
 * 제공량·잔여가 null 이다. 사용량(`usedSamples`)은 무제한이어도 센다. [reservedSamples] 는 예약 수량이 아니라 공간의 열린(READY·ACTIVE) 녹음 수다 —
 * 0 보다 크면 끝난 뒤 반영될 녹음이 있다(계약 필드 이름은 그대로 둔다).
 */
data class RecordingUsageResult(
    val workspaceId: String,
    val enforced: Boolean,
    val kind: UsagePeriodKind? = null,
    val period: BillingPeriod? = null,
    val unlimited: Boolean? = null,
    val allowanceSamples: Long? = null,
    val usedSamples: Long? = null,
    val reservedSamples: Long? = null,
    val remainingSamples: Long? = null,
)
