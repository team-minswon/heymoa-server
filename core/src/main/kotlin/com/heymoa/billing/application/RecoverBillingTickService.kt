package com.heymoa.billing.application

import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

/**
 * 복구 tick. 리스가 지난 PROCESSING 과 다시 볼 때가 된 UNKNOWN 을 집는다(승인 시도·환불). 보낸 승인은 조회로만 확정하고(다시 보내지
 * 않는다), 환불은 조회해서 아직 취소가 아니면 다시 보낸다. 리스 만료는 실패 확정이 아니다. 끝에서 만료된 시작 전 등록과 리스가 지난 발급 중
 * 등록을 닫고([ExpireBillingSetupsHandler]) 결제 이상 감시를
 * 돈다([WatchBillingHandler]). 집행 목록도 결제 root 행도 없으면 존재 확인 한 번으로 끝나고([BillingWorkerGate]),
 * 공간별 집행 여부는 보지 않는다.
 * **트랜잭션 밖에서만 부른다**([RunBillingTickService] 와 같은 이유).
 */
@Service
class RecoverBillingTickService(
    private val attempts: PaymentAttemptRepository,
    private val charge: ChargeAttemptHandler,
    private val refunds: RefundRepository,
    private val refund: CancelRefundHandler,
    private val keyDeletion: BillingKeyDeletionHandler,
    private val expireSetups: ExpireBillingSetupsHandler,
    private val watch: WatchBillingHandler,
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
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "결제 복구 tick 은 트랜잭션 밖에서 불러야 합니다" }
        if (!gate.isOpen()) return 0
        unexpectedInTick = false
        val recoverAt = clock.instant()
        val recovered = attempts.claimRecoverable(recoverAt, recoverAt + properties.lease, properties.claimBatchSize)
            .count {
                runCatching {
                    charge.recover(it, clock)
                }.onFailure { e -> failed("attemptId", it.id, e) }.getOrDefault(false)
            }
        val refundAt = clock.instant()
        val refunded = refunds.claimRecoverable(refundAt, refundAt + properties.lease, properties.claimBatchSize)
            .count {
                runCatching { refund.recover(it, clock) }.onFailure { e -> failed("refundId", it.id, e) }.isSuccess
            }
        val deleted = keyDeletion.deleteDue(clock)
        val expired = expireSetups.expire(clock.instant())
        // 이 tick 이 처리한 뒤의 상태를 센다. 밀린 일·수동 확인·불변식 위반이 있으면 ERROR 한 줄(같은 건수는 한 시간에 한 번)
        watch.watch(clock.instant())
        // 예상 못 한 실패 없이 지나간 tick 뒤에 다시 나면 새 실패로 보고 스택을 붙인다
        if (!unexpectedInTick) lastUnexpected = null
        val total = recovered + refunded + deleted + expired
        if (total > 0) {
            log.info(
                "결제 복구 tick 완료: attemptCount={}, refundCount={}, keyDeletionCount={}, expiredSetupCount={}",
                recovered,
                refunded,
                deleted,
                expired,
            )
        }
        return total
    }

    private fun failed(key: String, id: String?, e: Throwable) {
        val name = e.javaClass.simpleName
        // 업무 예외는 예상된 실패라 이름만 남긴다. 예상 못 한 실패는 처음 한 번 스택을 붙이고 반복은 이름만 남긴다
        if (e !is BaseException) unexpectedInTick = true
        if (e !is BaseException && name != lastUnexpected) {
            lastUnexpected = name
            log.warn("결제 복구 실패: {}={}, exception={}", key, id, name, e)
        } else {
            log.warn("결제 복구 실패: {}={}, exception={}", key, id, name)
        }
    }
}
