package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.billing.domain.RemoteTransactionReason
import com.heymoa.billing.domain.RemoteTransactionReason.AMOUNT_MISMATCH
import com.heymoa.billing.domain.RemoteTransactionReason.CURRENCY_MISMATCH
import com.heymoa.billing.domain.RemoteTransactionReason.FINGERPRINT_CONFLICT
import com.heymoa.billing.domain.RemoteTransactionReason.KEY_MISMATCH
import com.heymoa.billing.domain.RemoteTransactionReason.PARTIAL_CANCEL
import com.heymoa.billing.domain.RemoteTransactionReason.UNKNOWN_APPROVAL
import com.heymoa.billing.domain.RemoteTransactionReason.UNKNOWN_CANCEL
import com.heymoa.billing.domain.RemoteTransactionReason.UNMATCHED
import com.heymoa.billing.domain.RemoteTransactionReason.UNSUPPORTED_STATUS
import com.heymoa.billing.domain.RemoteTransactionStatus
import com.heymoa.billing.domain.RemoteTransactionStatus.MATCHED
import com.heymoa.billing.domain.RemoteTransactionStatus.PENDING_APPLY
import com.heymoa.billing.domain.RemoteTransactionStatus.QUARANTINED
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * 저장한 원격 거래를 우리 시도·환불과 **연결하고 분류만** 한다(APP-1561 적용 뼈대). 금전 효과(권한 지급·회수, 환불 확정, 구독 종료)는
 * 적용하지 않고 [PENDING_APPLY] 로 남긴다. 목록에 없다는 이유로 우리 기록을 실패·재청구·회수하지 않는다(이 handler 는 목록에 있는 것만 본다).
 *
 * 연결은 같은 상점의 결제 키·주문 번호로만 한다(금액·시각이 비슷하다는 이유로 잇지 않는다). 둘 다 있으면 둘이 같은 시도를 가리켜야 한다.
 *
 * | 원격 | 우리 | 분류 |
 * |---|---|---|
 * | 승인(DONE) | 같은 결제 키로 SUCCEEDED | MATCHED |
 * | 승인 | 결과 불명·진행 중·실패(승인 사실을 모름) | PENDING_APPLY `UNKNOWN_APPROVAL` |
 * | 취소(CANCELED) 전액 | 그 취소 키로 SUCCEEDED 환불 | MATCHED |
 * | 취소 전액 | 그 밖(PG 화면 직접 취소, 진행 중 환불의 결과 등) | PENDING_APPLY `UNKNOWN_CANCEL` |
 * | 연결 없음 / 키 어긋남 / 금액·통화 모순 / 부분 취소 / 같은 키 다른 내용 | | QUARANTINED, 연결한 시도는 수동 확인 |
 * | 그 밖의 상태(ABORTED 등) | | QUARANTINED `UNSUPPORTED_STATUS`(시도는 건드리지 않는다) |
 *
 * 행마다 TX 하나다. 시도에 수동 확인을 세울 때만 결제 잠금 순서(root → 시도)를 따른다 — staging 행을 쥔 채 root 를 잠그지만 수집 TX 는
 * root 를 잠그지 않아 순서가 엇갈리지 않는다.
 */
@Component
class ClassifyRemoteTransactionsHandler(
    private val repository: TransactionCollectionRepository,
    private val attempts: PaymentAttemptRepository,
    private val subscriptions: SubscriptionRepository,
    private val refunds: RefundRepository,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 분류한 행 수. */
    // 한 행의 실패가 뒤의 행을 막지 않게 행마다 삼킨다. 실패한 행은 RECEIVED 로 남아 다음 tick 이 다시 본다
    fun classifyReceived(limit: Int, clock: Clock): Int = repository.findReceivedIds(limit).count { id ->
        runCatching { transactionTemplate.execute { classifyOne(id, clock) } == true }
            .onFailure { log.warn("원격 거래 분류 실패: remoteTransactionId={}, exception={}", id, it.javaClass.simpleName) }
            .getOrDefault(false)
    }

    private fun classifyOne(id: String, clock: Clock): Boolean {
        val staged = repository.lockReceived(id) ?: return false
        val tx = staged.transaction
        val attempt = findAttempt(staged)
        val classification = when {
            attempt == null -> quarantine(UNMATCHED)
            attempt.second -> quarantine(KEY_MISMATCH)
            staged.conflictingFingerprint != null -> quarantine(FINGERPRINT_CONFLICT)
            else -> classify(tx, attempt.first)
        }
        val flag = classification.status == QUARANTINED && classification.reason != UNSUPPORTED_STATUS
        val link = attempt?.first?.let { AttemptLink(requireNotNull(it.id), it.subscriptionId, it.contractId) }
        if (flag && link != null) flagManualReview(link)
        if (classification.reason == KEY_MISMATCH) doubleApproval(id, tx, requireNotNull(attempt).first)
        repository.classify(id, classification.copy(attempt = link), clock.instant())
        val level = if (classification.status == QUARANTINED) Level.WARN else Level.INFO
        log.atLevel(level).log(
            "원격 거래 분류 완료: remoteTransactionId={}, attemptId={}, status={}, reason={}",
            id,
            link?.attemptId,
            classification.status,
            classification.reason,
        )
        return true
    }

    private fun classify(tx: RemoteTransaction, attempt: PaymentAttempt): Classification {
        if (tx.currency != attempt.currency) return quarantine(CURRENCY_MISMATCH)
        return when (tx.status) {
            APPROVED -> when {
                tx.amount != attempt.amountKrw -> quarantine(AMOUNT_MISMATCH)
                attempt.status == AttemptStatus.SUCCEEDED -> Classification(MATCHED, null)
                else -> Classification(PENDING_APPLY, UNKNOWN_APPROVAL)
            }

            CANCELED -> {
                if (tx.amount != attempt.amountKrw) return quarantine(PARTIAL_CANCEL)
                val refund = refunds.findEffectSlotByAttemptId(requireNotNull(attempt.id))
                if (refund?.status == RefundStatus.SUCCEEDED && refund.remoteTransactionKey == tx.remoteKey) {
                    Classification(MATCHED, null, refundId = refund.id)
                } else {
                    // 진행 중인 우리 환불이 있으면 이어 둔다. 그 환불의 결과인지 외부 취소인지는 적용 절반이 PG 상세로 가린다
                    Classification(PENDING_APPLY, UNKNOWN_CANCEL, refundId = refund?.id)
                }
            }

            PARTIAL_CANCELED -> quarantine(PARTIAL_CANCEL)

            else -> quarantine(UNSUPPORTED_STATUS)
        }
    }

    /** 연결한 시도와 「결제 키·주문 번호가 서로 다른 시도를 가리킨다(또는 시도의 결제 키가 다르다)」 여부. 연결이 없으면 null. */
    private fun findAttempt(staged: StagedTransaction): Pair<PaymentAttempt, Boolean>? {
        val tx = staged.transaction
        val byPayment = tx.paymentKey?.let { repository.findAttemptIdByPaymentKey(staged.scope, it) }
        val byOrder = tx.orderId?.let { repository.findAttemptIdByOrderId(staged.scope, it) }
        val id = byPayment ?: byOrder ?: return null
        val attempt = requireNotNull(attempts.findById(id))
        val mismatch = (byPayment != null && byOrder != null && byPayment != byOrder) ||
            (tx.orderId != null && tx.orderId != attempt.orderId) ||
            (tx.paymentKey != null && attempt.paymentKey != null && tx.paymentKey != attempt.paymentKey)
        return attempt to mismatch
    }

    // 까닭은 staging 행이 갖는다. 시도의 errorCode(COMPENSATION_REQUIRED 등)는 덮지 않는다
    private fun flagManualReview(link: AttemptLink) {
        subscriptions.findByIdForUpdate(link.subscriptionId)
        val attempt = requireNotNull(attempts.findByIdForUpdate(link.attemptId))
        if (attempt.requiresManualReview) return
        attempt.flagManualReview()
        attempts.save(attempt)
    }

    /** 같은 주문에 우리 승인과 다른 결제 키의 승인(DONE)이 PG 목록에 있다. 알림이 이 문구로 읽는다(harness/rules/logging.md). */
    private fun doubleApproval(remoteTransactionId: String, tx: RemoteTransaction, attempt: PaymentAttempt) {
        val sameOrder = tx.orderId == attempt.orderId
        if (tx.status != APPROVED || attempt.status != AttemptStatus.SUCCEEDED || !sameOrder) return
        if (tx.paymentKey == attempt.paymentKey) return
        log.warn(
            "결제 이중 승인 의심: workspaceId={}, attemptId={}, orderId={}, reason=KEY_MISMATCH, remoteTransactionId={}",
            subscriptions.findById(attempt.subscriptionId)?.workspaceId,
            attempt.id,
            attempt.orderId,
            remoteTransactionId,
        )
    }

    private fun quarantine(reason: RemoteTransactionReason) = Classification(QUARANTINED, reason)

    private companion object {
        const val APPROVED = "DONE"
        const val CANCELED = "CANCELED"
        const val PARTIAL_CANCELED = "PARTIAL_CANCELED"
    }
}
