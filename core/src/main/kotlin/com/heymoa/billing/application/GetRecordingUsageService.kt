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
