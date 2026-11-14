package com.heymoa.billing.application

import com.heymoa.shared.domain.BaseException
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

    /** 마지막으로 스택을 붙인 예상 못 한 실패(예외 이름). 같은 실패가 tick 마다 반복되면 첫 번째만 스택을 붙인다(rule `logging` 폴링). */
    @Volatile
    private var lastUnexpected: String? = null

    @Volatile
    private var unexpectedInTick = false

    operator fun invoke(clock: Clock = this.clock): Int {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "결제 갱신 tick 은 트랜잭션 밖에서 불러야 합니다" }
        if (!gate.isOpen()) return 0
        unexpectedInTick = false
        val now = clock.instant()
        val renewed = subscriptions.findRenewalDueIds(
            now,
            now - properties.renewalOverdueAfter,
            properties.plan.policyVersion,
            properties.claimBatchSize,
        )
            .count { id ->
                runCatching { renewals.renew(id, clock.instant()) }
                    .onFailure { failed("subscriptionId", id, it) }
                    .getOrDefault(false)
            }
        // 예상 못 한 실패 없이 지나간 tick 뒤에 다시 나면 새 실패로 보고 스택을 붙인다
        if (!unexpectedInTick) lastUnexpected = null
        if (renewed > 0) log.info("결제 갱신 tick 완료: count={}", renewed)
        return renewed
    }

    private fun failed(key: String, id: String?, e: Throwable) {
        val name = e.javaClass.simpleName
        // 업무 예외는 예상된 실패라 이름만 남긴다. 예상 못 한 실패는 처음 한 번 스택을 붙이고 반복은 이름만 남긴다
        if (e !is BaseException) unexpectedInTick = true
        if (e !is BaseException && name != lastUnexpected) {
            lastUnexpected = name
            log.warn("결제 갱신 실패: {}={}, exception={}", key, id, name, e)
        } else {
            log.warn("결제 갱신 실패: {}={}, exception={}", key, id, name)
        }
    }
}
