package com.heymoa.billing.application

import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

/**
 * 감시 tick. 결제 이상 감시([WatchBillingHandler])를 복구 tick 과 따로 돌린다 — 복구가 PG·DB 를 기다리며 멈춰도 결과 불명 승인의 수동 확인이
 * 첫 전송 뒤 `billing.unknown-alert-after` + 감시 주기 안에 선다. 집행 목록도 결제 root 행도 없으면 존재 확인 한 번으로 끝나고 감시하지
 * 않는다([BillingWorkerGate]). **트랜잭션 밖에서만 부른다.** ERROR 를 남겼으면 true.
 */
@Service
class RunBillingWatchTickService(
    private val watch: WatchBillingHandler,
    private val gate: BillingWorkerGate,
    private val clock: Clock,
) {
    operator fun invoke(clock: Clock = this.clock): Boolean {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "결제 감시 tick 은 트랜잭션 밖에서 불러야 합니다" }
        if (!gate.isOpen()) return false
        return watch.watch(clock.instant())
    }
}
