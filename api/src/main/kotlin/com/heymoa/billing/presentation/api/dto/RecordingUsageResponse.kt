package com.heymoa.billing.presentation.api.dto

import com.heymoa.billing.application.dto.RecordingUsageResult
import com.heymoa.billing.domain.RecordingSamples
import com.heymoa.billing.domain.UsagePeriodKind
import java.time.Instant

/**
 * 이번 기간 녹음 사용량. 내부 단위는 16kHz 샘플이고 `*Minutes` 는 표시용 내림 값이다. 집행 대상이 아니면 `enforced=false` 와 나머지 null,
 * 지급의 제공량이 무제한(유료)이면 `unlimited=true` 이고 제공량·잔여가 null 이다.
 */
data class RecordingUsageResponse(
    val enforced: Boolean,
    val periodKind: UsagePeriodKind?,
    val periodStart: Instant?,
    val periodEnd: Instant?,
    val unlimited: Boolean?,
    val sampleRate: Long?,
    val allowanceSamples: Long?,
    val usedSamples: Long?,
    val recordingInProgress: Boolean?,
    val remainingSamples: Long?,
    val allowanceMinutes: Long?,
    val usedMinutes: Long?,
    val remainingMinutes: Long?,
) {
    companion object {
        fun from(result: RecordingUsageResult): RecordingUsageResponse = RecordingUsageResponse(
            enforced = result.enforced,
            periodKind = result.kind,
            periodStart = result.period?.start,
            periodEnd = result.period?.end,
            unlimited = result.unlimited,
            sampleRate = if (result.enforced) RecordingSamples.SAMPLE_RATE else null,
            allowanceSamples = result.allowanceSamples,
            usedSamples = result.usedSamples,
            recordingInProgress = result.recordingInProgress,
            remainingSamples = result.remainingSamples,
            allowanceMinutes = result.allowanceSamples?.let(RecordingSamples::floorMinutes),
            usedMinutes = result.usedSamples?.let(RecordingSamples::floorMinutes),
            remainingMinutes = result.remainingSamples?.let(RecordingSamples::floorMinutes),
        )
    }
}
