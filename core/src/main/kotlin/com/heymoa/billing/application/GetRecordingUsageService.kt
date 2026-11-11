package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RecordingUsageResult
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.FreeMonth
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.RecordingSamples
import com.heymoa.billing.domain.UsagePeriodKind
import com.heymoa.billing.domain.recordingAllowanceSamples
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 공간의 이번 기간 녹음 사용량 조회(멤버 누구나). 기간은 녹음 시작과 같은 규칙이다 — 유효한 PAID 지급, 없으면 그 달(Asia/Seoul)의 FREE.
 * **아무것도 만들지 않는다** — 아직 녹음이 없어 지급·잔고 행이 없으면 설정의 Free 제공량과 사용 0 으로 답한다.
 */
@Service
class GetRecordingUsageService(
    private val access: WorkspaceAccessHandler,
    private val subscriptions: SubscriptionRepository,
    private val grants: EntitlementGrantRepository,
    private val usage: RecordingUsageRepository,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String, userId: String): RecordingUsageResult {
        access.requireMember(workspaceId, userId)
        if (!properties.enforces(workspaceId)) return RecordingUsageResult(workspaceId, enforced = false)
        val now = clock.instant()
        val effective = subscriptions.findByWorkspaceId(workspaceId)?.id?.let {
            grants.findEffective(it, now)
        }.orEmpty()
        val grant = effective.firstOrNull { it.sourceKind == GrantSourceKind.PAID }
            ?: effective.firstOrNull { it.sourceKind == GrantSourceKind.GRACE }
            ?: effective.firstOrNull { it.sourceKind == GrantSourceKind.FREE }
        val period = grant?.id?.let(usage::findPeriodByGrantId)
        val allowance = if (grant != null) {
            grant.recordingAllowanceSamples()
        } else {
            RecordingSamples.ofMillis(properties.free.recordingAllowanceMinutes * MS_PER_MINUTE)
        }
        val used = period?.usedSamples ?: 0
        // 계약 필드 이름은 예약 시절 그대로다. 수량을 잡지 않으므로 「아직 used 에 반영되지 않은 녹음이 있다」는 표시로 열린 녹음 수를 싣는다
        val openRecordings = usage.countOpenRecordingsByWorkspaceId(workspaceId)
        return RecordingUsageResult(
            workspaceId = workspaceId,
            enforced = true,
            kind = if (grant?.sourceKind?.paidLike == true) UsagePeriodKind.PAID else UsagePeriodKind.FREE,
            period = grant?.let { BillingPeriod(it.startsAt, requireNotNull(it.endsAt)) } ?: FreeMonth.of(now).second,
            unlimited = allowance == null,
            allowanceSamples = allowance,
            usedSamples = used,
            reservedSamples = openRecordings,
            remainingSamples = allowance?.let { (it - used).coerceAtLeast(0) },
        )
    }

    companion object {
        private const val MS_PER_MINUTE = 60_000L
    }
}
