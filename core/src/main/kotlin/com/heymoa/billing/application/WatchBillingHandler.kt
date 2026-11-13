package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * 결제 이상 감시(APP-1575). 자기 tick([RunBillingWatchTickService], `billing.tick.watch-interval`)에서 돈다 — 복구 tick 이 PG·DB 를 기다리며
 * 멈춰도 감시는 따로 돈다.
 *
 * 1. 첫 전송 뒤 `billing.unknown-alert-after` 를 넘긴 미확정 승인에 수동 확인을 세우고 건마다 WARN `결제 승인 결과 불명: …, manualReview=true`
 *    한 줄을 남긴다. 조회가 돌았는지·집었는지와 무관하다. 허용 지연은 감시 주기 하나(기본 30초)다
 * 2. [BillingWatchCounts] 를 세어 하나라도 0 이 아니면 ERROR 한 줄을 남긴다 — 저장소의 알림 규칙(`heymoa error logs`)이 ERROR 만 보므로
 *    지표·새 채널 없이 사람에게 닿는다. 같은 건수는 인스턴스마다 `billing.watch.repeat-every` 에 한 번만, 건수가 바뀌면 바로 다시 남긴다.
 *    모두 0 이 되면 기억을 지워 다시 생기면 바로 알린다
 * 3. 끝까지 성공하면 마지막 성공 시각 게이지를 갱신한다([BillingMetrics.watchSucceeded]). 중간에 던지면 갱신하지 않는다
 */
@Component
class WatchBillingHandler(
    private val repository: BillingWatchRepository,
    private val properties: BillingProperties,
    private val metrics: BillingMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var last: Pair<BillingWatchCounts, Instant>? = null

    /** ERROR 를 남겼으면 true. */
    fun watch(now: Instant): Boolean {
        repository.flagOverdueCharges(now - properties.unknownAlertAfter, now).forEach {
            // 결제 알림 규칙(heymoa 결제 WARN)이 manualReview=true 로 읽는다(harness/rules/logging.md). reason 은 시도에 남은 코드다
            log.warn(
                "결제 승인 결과 불명: workspaceId={}, attemptId={}, orderId={}, manualReview=true, reason={}",
                it.workspaceId,
                it.attemptId,
                it.orderId,
                it.errorCode,
            )
        }
        val alarmed = alarm(now)
        metrics.watchSucceeded(now)
        return alarmed
    }

    private fun alarm(now: Instant): Boolean {
        val watch = properties.watch
        val watched = repository.count(
            now,
            now - watch.staleAfter,
            now - watch.policyEndedWithin,
            properties.plan.policyVersion,
        )
        metrics.watched(watched)
        val counts = watched.alarm
        if (counts.clear) {
            last = null
            return false
        }
        val previous = last
        if (previous != null && previous.first == counts && now < previous.second + watch.repeatEvery) return false
        last = counts to now
        // 알림 규칙이 이 문구로 묶는다(harness/rules/logging.md 「운영 대시보드·알림이 의존하는 로그」). 건수만 싣는다
        log.error(
            "결제 이상 감지: stalledAttemptCount={}, stalledRefundCount={}, stalledSetupCount={}, " +
                "stalledRemoteTransactionCount={}, " +
                "reviewAttemptCount={}, reviewRefundCount={}, " +
                "quarantinedTransactionCount={}, keyDeletionReviewCount={}, unboundApprovalCount={}, " +
                "paidCycleWithoutApprovalCount={}, " +
                "activeWithoutGrantCount={}, refundedWithActiveGrantCount={}, policyEndedCount={}",
            counts.stalledAttempts,
            counts.stalledRefunds,
            counts.stalledSetups,
            counts.stalledRemoteTransactions,
            counts.reviewAttempts,
            counts.reviewRefunds,
            counts.quarantinedTransactions,
            counts.keyDeletionReviews,
            counts.unboundApprovals,
            counts.paidCyclesWithoutApproval,
            counts.activeWithoutGrant,
            counts.refundedWithActiveGrant,
            counts.policyEndedSubscriptions,
        )
        return true
    }
}
