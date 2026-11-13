package com.heymoa.billing.application

import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

/**
 * 실행 tick. 예정 시각이 된 PENDING 승인 시도, 그다음 PENDING 환불을 실행한다 — 같은 tick 에서 그 승인 결과가 만든 보상 환불까지
 * 이어진다. 승인 전송을 쉬는 동안([ChargeSendPause])은 승인을 집지 않는다. 카드 발급은 카드 제출 요청이 한다(tick 이 아니다). 집행 목록도 결제 root 행도 없으면 존재 확인 한 번으로
 * 끝난다([BillingWorkerGate]). 조회는 실행을 트리거하지 않고 이 tick 만이 한다. 공간별 집행 여부는 보지 않는다 — 이미 생긴 행은 끝까지 처리한다.
 *
 * **트랜잭션 밖에서만 부른다**(claim·결과는 각자 짧은 TX). 상위 TX 가 있으면 claim·PG 호출·결과가 한 TX 에 묶여 HTTP 동안 잠금을 쥐므로
 * 시작하지 않고 거절한다. 시각은 처리하는 자리마다 [Clock] 에서 다시 읽는다. 처리한 건수를 돌려준다.
 */
@Service
class RunBillingTickService(
    private val attempts: PaymentAttemptRepository,
    private val charge: ChargeAttemptHandler,
    private val pause: ChargeSendPause,
    private val refunds: RefundRepository,
    private val refund: CancelRefundHandler,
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
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "결제 실행 tick 은 트랜잭션 밖에서 불러야 합니다" }
        // 목록도 결제 행도 없으면(운영 기본값) 존재 확인 한 번으로 끝낸다
        if (!gate.isOpen()) return 0
        unexpectedInTick = false
        val chargeAt = clock.instant()
        // 승인 전송을 쉬는 중이면 집지 않는다. 집으면 claimGeneration 이 올라 수동 확인 한도를 헛되이 쓴다. 환불은 그대로 집는다
        val due = if (pause.isPaused(chargeAt)) {
            emptyList()
        } else {
            attempts.claimDue(chargeAt, chargeAt + properties.lease, properties.claimBatchSize)
        }
        // 묶음 도중 보류가 시작돼 보내지 않고 되돌린 건(false)은 세지 않는다
        val charged = due.count {
            runCatching {
                charge.charge(it, clock)
            }.onFailure { e -> failed("attemptId", it.id, e) }.getOrDefault(false)
        }
        val refundAt = clock.instant()
        val refunded = refunds.claimDue(refundAt, refundAt + properties.lease, properties.claimBatchSize)
            .count {
                runCatching { refund.cancel(it, clock) }.onFailure { e -> failed("refundId", it.id, e) }.isSuccess
            }
        // 예상 못 한 실패 없이 지나간 tick 뒤에 다시 나면 새 실패로 보고 스택을 붙인다
        if (!unexpectedInTick) lastUnexpected = null
        val total = charged + refunded
        if (total > 0) {
            log.info(
                "결제 실행 tick 완료: attemptCount={}, refundCount={}",
                charged,
                refunded,
            )
        }
        return total
    }

    // 실패한 건은 리스가 지나면 복구 tick 이 다시 집는다
    private fun failed(key: String, id: String?, e: Throwable) {
        val name = e.javaClass.simpleName
        // 업무 예외는 예상된 실패라 이름만 남긴다. 예상 못 한 실패는 처음 한 번 스택을 붙이고 반복은 이름만 남긴다
        if (e !is BaseException) unexpectedInTick = true
        if (e !is BaseException && name != lastUnexpected) {
            lastUnexpected = name
            log.warn("결제 실행 실패: {}={}, exception={}", key, id, name, e)
        } else {
            log.warn("결제 실행 실패: {}={}, exception={}", key, id, name)
        }
    }
}
