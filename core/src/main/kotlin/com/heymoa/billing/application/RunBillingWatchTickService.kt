package com.heymoa.billing.application

import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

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
