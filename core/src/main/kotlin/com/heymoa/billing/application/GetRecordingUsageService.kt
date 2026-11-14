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
 * 공간의 이번 기간 녹음 사용량 조회(멤버 누구나). 판매 가능한 공간([BillingProviderRegistry.sellable])이 아니면 `enforced=false` 다. 기간은 녹음 시작과 같은 규칙이다 — 유효한 PAID 지급, 없으면 갱신 대기 지급, 없으면 그 달
 * (Asia/Seoul)의 FREE. 유료 기간의 사용량은 그 결제 기간에 속한 지급들의 잔고 합이다(갱신 대기 중 녹음이 승인 뒤에도 보이게).
 * **아무것도 만들지 않는다** — 아직 녹음이 없어 지급·잔고 행이 없으면 설정의 Free 제공량과 사용 0 으로 답한다.
 */
@Service
class GetRecordingUsageService(
    private val access: WorkspaceAccessHandler,
    private val subscriptions: SubscriptionRepository,
    private val grants: EntitlementGrantRepository,
    private val usage: RecordingUsageRepository,
    private val renewals: RenewSubscriptionHandler,
    private val registry: BillingProviderRegistry,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String, userId: String): RecordingUsageResult {
        access.requireMember(workspaceId, userId)
        if (!registry.sellable(workspaceId)) return RecordingUsageResult(workspaceId, enforced = false)
        val now = clock.instant()
        val root = subscriptions.findByWorkspaceId(workspaceId)
        val effective = root?.id?.let { grants.findEffective(it, now) }.orEmpty()
        val paid = effective.firstOrNull { it.sourceKind == GrantSourceKind.PAID }
            ?: effective.firstOrNull { it.sourceKind == GrantSourceKind.RENEWAL_PENDING }
        // 기간 끝과 갱신 tick 사이의 틈은 갱신 대기 기간이다 — 아직 회차·잔고 행이 없어 무제한·사용 0 으로 답한다
        if (paid == null && root != null && renewals.awaitsOpening(root, now)) {
            return RecordingUsageResult(
                workspaceId = workspaceId,
                enforced = true,
                kind = UsagePeriodKind.PAID,
                period = root.nextPeriod(),
                unlimited = true,
                allowanceSamples = null,
                usedSamples = 0,
                recordingInProgress = usage.countOpenRecordingsByWorkspaceId(workspaceId) > 0,
                remainingSamples = null,
            )
        }
        val grant = paid ?: effective.firstOrNull { it.sourceKind == GrantSourceKind.FREE }
        val period = grant?.let { BillingPeriod(it.startsAt, requireNotNull(it.endsAt)) } ?: FreeMonth.of(now).second
        val allowance = if (grant != null) {
            grant.recordingAllowanceSamples()
        } else {
            RecordingSamples.ofMillis(properties.free.recordingAllowanceMinutes * MS_PER_MINUTE)
        }
        // 유료 결제 기간은 갱신 대기 지급과 승인 뒤 PAID 지급의 잔고에 나뉘어 쌓인다 — 그 결제 기간의 합을 보인다
        val used = when {
            grant == null -> 0
            grant.sourceKind.paidLike -> usage.sumUsedSamplesOfPaidPeriod(grant.subscriptionId, period)
            else -> grant.id?.let(usage::findPeriodByGrantId)?.usedSamples ?: 0
        }
        return RecordingUsageResult(
            workspaceId = workspaceId,
            enforced = true,
            kind = if (grant?.sourceKind?.paidLike == true) UsagePeriodKind.PAID else UsagePeriodKind.FREE,
            period = period,
            unlimited = allowance == null,
            allowanceSamples = allowance,
            usedSamples = used,
            recordingInProgress = usage.countOpenRecordingsByWorkspaceId(workspaceId) > 0,
            remainingSamples = allowance?.let { (it - used).coerceAtLeast(0) },
        )
    }

    companion object {
        private const val MS_PER_MINUTE = 60_000L
    }
}
