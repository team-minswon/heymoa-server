package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 갱신 tick. 유료 기간이 끝난 집행 대상 root 마다 다음 주기 갱신을 열거나(PENDING 승인 시도까지) 해지 예약·청구 중단이면 닫는다.
 * 미납 유예(`billing.past-due-grace`)가 끝난 PAST_DUE root 는 갱신 cycle 을 ABANDONED 로, 구독을 ENDED/UNPAID 로 닫는다.
 * PG 는 부르지 않는다 — 승인은 실행 tick 이 한다. 집행 목록이 비면 SQL 없이 끝난다(운영 기본값).
 * **트랜잭션 밖에서만 부른다**(root 마다 짧은 TX). 처리한 root 수를 돌려준다.
 */
@Service
class RunBillingRenewalTickService(
    private val subscriptions: SubscriptionRepository,
    private val renewals: RenewSubscriptionHandler,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 시험이 기간 끝으로 시계를 옮겨 부른다. */
    operator fun invoke(now: Instant): Int = invoke(Clock.offset(clock, Duration.between(clock.instant(), now)))

    operator fun invoke(clock: Clock = this.clock): Int {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "결제 갱신 tick 은 트랜잭션 밖에서 불러야 합니다" }
        val enforced = properties.enforcedWorkspaceIds
        if (enforced.isEmpty()) return 0
        val now = clock.instant()
        val renewed = subscriptions.findRenewalDueIds(
            now,
            now - properties.pastDueGrace,
            properties.plan.policyVersion,
            properties.claimBatchSize,
            enforced,
        )
            .count { id ->
                runCatching { renewals.renew(id, clock.instant()) }
                    .onFailure { log.warn("결제 갱신 실패: subscriptionId={}, exception={}", id, it.javaClass.simpleName) }
                    .getOrDefault(false)
            }
        if (renewed > 0) log.info("결제 갱신 tick 완료: count={}", renewed)
        return renewed
    }
}
