package com.heymoa.billing.application

import com.heymoa.billing.application.exception.RecordingQuotaExceededException
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.FreeMonth
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.UsagePeriod
import com.heymoa.billing.domain.UsageSession
import com.heymoa.billing.domain.recordingAllowanceSamples
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.workspace.application.WorkspaceMemberChangeHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

@Component
class RecordingUsageHandler(
    private val usage: RecordingUsageRepository,
    private val subscriptions: SubscriptionRepository,
    private val grants: EntitlementGrantRepository,
    private val commandHandler: BillingCommandHandler,
    private val renewals: RenewSubscriptionHandler,
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val registry: BillingProviderRegistry,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) : RecordingUsagePort {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun prepare(workspaceId: String, at: Instant): RecordingUsageTarget? {
        if (!registry.sellable(workspaceId)) return null
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "사용량 준비는 트랜잭션 밖에서 부릅니다" }
        val root = subscriptions.findByWorkspaceId(workspaceId) ?: openRoot(workspaceId)
        val subscriptionId = requireNotNull(root.id)
        val effective = effectiveGrant(subscriptionId, at)
        val renewed = effective?.sourceKind?.paidLike != true && openRenewalInGap(root, at)
        val grant = (if (renewed) effectiveGrant(subscriptionId, at) else effective)
            ?: inTx { usage.insertFreeGrantIfAbsent(freeGrant(subscriptionId, at)) }
        val grantId = requireNotNull(grant.id)
        val period = usage.findPeriodByGrantId(grantId) ?: inTx {
            usage.openPeriodIfAbsent(UsagePeriod.open(subscriptionId, grantId, grant.recordingAllowanceSamples()))
        }
        return RecordingUsageTarget(workspaceId, requireNotNull(period.id), subscriptionId, grantId)
    }

    override fun isCurrent(target: RecordingUsageTarget, at: Instant): Boolean =
        effectiveGrant(target.subscriptionId, at)?.id == target.grantId

    private fun effectiveGrant(subscriptionId: String, at: Instant): EntitlementGrant? {
        val effective = grants.findEffective(subscriptionId, at)
        return effective.firstOrNull { it.sourceKind == GrantSourceKind.PAID }
            ?: effective.firstOrNull { it.sourceKind == GrantSourceKind.RENEWAL_PENDING }
            ?: effective.firstOrNull { it.sourceKind == GrantSourceKind.FREE }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun open(sessionId: String, target: RecordingUsageTarget) {
        val period = requireNotNull(usage.findPeriodByGrantId(target.grantId)) {
            "기간 잔고가 없습니다: usagePeriodId=${target.usagePeriodId}"
        }
        if (!period.admitsNewRecording) throw RecordingQuotaExceededException()
        usage.saveSession(UsageSession.open(sessionId, target.workspaceId, target.usagePeriodId))
        log.info(
            "녹음 사용 기록 시작 완료: sessionId={}, workspaceId={}, usagePeriodId={}, remainingSamples={}",
            sessionId,
            target.workspaceId,
            target.usagePeriodId,
            period.remainingSamples,
        )
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun settle(sessionId: String, audioSamples: Long) {
        if (properties.enforcedWorkspaceIds.isEmpty()) return
        val periodId = usage.findUsagePeriodIdOfSession(sessionId) ?: return
        val period = requireNotNull(usage.findPeriodByIdForUpdate(periodId)) { "기간 잔고가 없습니다: usagePeriodId=$periodId" }
        val session = requireNotNull(usage.findSessionForUpdate(sessionId)) { "사용 기록이 없습니다: sessionId=$sessionId" }
        val delta = session.settle(audioSamples)
        if (delta == 0L) return
        period.add(delta)
        usage.savePeriod(period)
        usage.saveSession(session)
        log.info(
            "녹음 사용량 정산 완료: sessionId={}, usagePeriodId={}, countedSamples={}, countedDelta={}",
            sessionId,
            periodId,
            session.countedSamples,
            delta,
        )
    }

    override fun tracksUsage(): Boolean = properties.enforcedWorkspaceIds.isNotEmpty()

    override fun usagePeriodIdOf(sessionId: String): String? =
        if (tracksUsage()) usage.findUsagePeriodIdOfSession(sessionId) else null

    private fun openRoot(workspaceId: String): Subscription =
        inTx { commandHandler.lockOrOpenRoot(workspaceMemberChangeHandler.lock(workspaceId)) }

    private fun openRenewalInGap(root: Subscription, at: Instant): Boolean =
        renewals.awaitsOpening(root, at) && renewals.renew(requireNotNull(root.id), at)

    private fun freeGrant(subscriptionId: String, at: Instant): EntitlementGrant {
        val (month, period) = FreeMonth.of(at)
        return EntitlementGrant.free(
            subscriptionId,
            month,
            period,
            properties.free.recordingAllowanceMinutes * MS_PER_MINUTE,
            properties.free.policyVersion,
        )
    }

    private fun <T : Any> inTx(block: () -> T): T = requireNotNull(transactionTemplate.execute { block() })

    companion object {
        private const val MS_PER_MINUTE = 60_000L
    }
}
