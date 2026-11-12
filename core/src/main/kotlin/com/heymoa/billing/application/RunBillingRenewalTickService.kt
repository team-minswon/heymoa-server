package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

/**
 * 갱신 tick. 유료 기간이 끝난 root 마다 다음 주기 갱신을 열거나(PENDING 승인 시도까지) 해지 예약·청구 중단이면 닫는다.
 * PG 는 부르지 않는다 — 승인은 실행 tick 이 한다. 집행 목록도 결제 root 행도 없으면 존재 확인 한 번으로 끝나고
 * ([BillingWorkerGate]), 공간별 집행 여부는 보지 않는다.
 * **트랜잭션 밖에서만 부른다**(root 마다 짧은 TX). 처리한 root 수를 돌려준다.
 */
@Service
class RunBillingRenewalTickService(
    private val subscriptions: SubscriptionRepository,
    private val renewals: RenewSubscriptionHandler,
    private val properties: BillingProperties,
    private val gate: BillingWorkerGate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(clock: Clock = this.clock): Int {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "결제 갱신 tick 은 트랜잭션 밖에서 불러야 합니다" }
        if (!gate.isOpen()) return 0
        val now = clock.instant()
        val renewed = subscriptions.findRenewalDueIds(now, properties.plan.policyVersion, properties.claimBatchSize)
            .count { id ->
                runCatching { renewals.renew(id, clock.instant()) }
                    .onFailure { log.warn("결제 갱신 실패: subscriptionId={}, exception={}", id, it.javaClass.simpleName) }
                    .getOrDefault(false)
            }
        if (renewed > 0) log.info("결제 갱신 tick 완료: count={}", renewed)
        return renewed
    }
}
