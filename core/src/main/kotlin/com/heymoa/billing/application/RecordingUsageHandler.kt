package com.heymoa.billing.application

import com.heymoa.billing.application.exception.RecordingQuotaExceededException
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.FreeMonth
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.UsagePeriod
import com.heymoa.billing.domain.UsageSession
import com.heymoa.billing.domain.recordingAllowanceSamples
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.workspace.application.WorkspaceMemberChangeHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * [RecordingUsagePort] 의 구현(APP-1562). 정산의 잠금은 **기간 잔고 → 세션 기록**이고 subscription 행은 잠그지 않는다. 시작([open])은
 * 아무것도 잠그지 않는다. 전사 쪽은 노트 → 세션을 쥔 채 [open]·[settle] 을 부르고, [prepare] 만 잠금 밖의 짧은 트랜잭션들이다.
 */
@Component
class RecordingUsageHandler(
    private val usage: RecordingUsageRepository,
    private val subscriptions: SubscriptionRepository,
    private val grants: EntitlementGrantRepository,
    private val commandHandler: BillingCommandHandler,
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val projectReader: ProjectReader,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) : RecordingUsagePort {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun prepare(workspaceId: String, at: Instant): RecordingUsageTarget? {
        if (!properties.enforces(workspaceId)) return null
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "사용량 준비는 트랜잭션 밖에서 부릅니다" }
        val subscriptionId = requireNotNull((subscriptions.findByWorkspaceId(workspaceId) ?: openRoot(workspaceId)).id)
        val grant = effectiveGrant(subscriptionId, at)
            ?: inTx { usage.insertFreeGrantIfAbsent(freeGrant(subscriptionId, at)) }
        val grantId = requireNotNull(grant.id)
        val period = usage.findPeriodByGrantId(grantId) ?: inTx {
            usage.openPeriodIfAbsent(UsagePeriod.open(subscriptionId, grantId, grant.recordingAllowanceSamples()))
        }
        return RecordingUsageTarget(workspaceId, requireNotNull(period.id), subscriptionId, grantId)
    }

    override fun isCurrent(target: RecordingUsageTarget, at: Instant): Boolean =
        effectiveGrant(target.subscriptionId, at)?.id == target.grantId

    /** [at] 에 유효한 PAID 지급, 없으면 미납 유예(GRACE), 없으면 FREE 지급. 준비와 재확인이 같은 규칙으로 고른다. */
    private fun effectiveGrant(subscriptionId: String, at: Instant): EntitlementGrant? {
        val effective = grants.findEffective(subscriptionId, at)
        return effective.firstOrNull { it.sourceKind == GrantSourceKind.PAID }
            ?: effective.firstOrNull { it.sourceKind == GrantSourceKind.GRACE }
            ?: effective.firstOrNull { it.sourceKind == GrantSourceKind.FREE }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun open(sessionId: String, target: RecordingUsageTarget) {
        // 잔고 행을 잠그지 않는다 — 봉인된 사용만 보고 수량을 잡지 않으므로 동시 시작끼리 줄 세울 것이 없다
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
    override fun settle(sessionId: String, projectId: String, audioSamples: Long) {
        // 집행 목록이 비면(운영 기본) 사용량 표에 닿지 않는다. 비어 있지 않으면 세션만으로는 공간을 몰라 기록 행을 찾아본다
        if (properties.enforcedWorkspaceIds.isEmpty()) return
        val periodId = usage.findUsagePeriodIdOfSession(sessionId) ?: return skipUntracked(sessionId, projectId)
        // 기간 → 기록 순으로 잠근다. 같은 기간의 다른 세션 정산과 used 를 덮어쓰지 않게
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

    override fun hasUsage(sessionId: String): Boolean =
        tracksUsage() && usage.findUsagePeriodIdOfSession(sessionId) != null

    /** 집행 공간인데 사용 기록이 없으면 집행 전에 시작한 녹음이다. 과거 사용량을 소급 차감하지 않는다. */
    private fun skipUntracked(sessionId: String, projectId: String) {
        val workspaceId = projectReader.findById(projectId)?.workspaceId ?: return
        if (!properties.enforces(workspaceId)) return
        log.info(
            "녹음 사용량 정산 건너뜀: sessionId={}, workspaceId={}, reason=no_usage_session",
            sessionId,
            workspaceId,
        )
    }

    /** 결제 명령과 같은 잠금(workspace → root)으로 root 를 연다. 구매 시작과 겹쳐도 workspace 잠금이 한 줄로 세운다. */
    private fun openRoot(workspaceId: String): Subscription =
        inTx { commandHandler.lockOrOpenRoot(workspaceMemberChangeHandler.lock(workspaceId)) }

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
