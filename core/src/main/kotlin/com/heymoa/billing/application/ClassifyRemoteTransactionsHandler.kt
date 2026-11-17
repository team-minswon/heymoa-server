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

@Component
class ClassifyRemoteTransactionsHandler(
    private val repository: TransactionCollectionRepository,
    private val attempts: PaymentAttemptRepository,
    private val subscriptions: SubscriptionRepository,
    private val refunds: RefundRepository,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun classifyReceived(limit: Int, clock: Clock): Int = repository.findReceivedIds(limit).count { id ->
        runCatching { transactionTemplate.execute { classifyOne(id, clock) } == true }
            .onFailure { log.warn("원격 거래 분류 실패: remoteTransactionId={}, exception={}", id, it.javaClass.simpleName) }
            .getOrDefault(false)
    }

    private fun classifyOne(id: String, clock: Clock): Boolean {
        val staged = repository.lockReceived(id) ?: return false
        val tx = staged.transaction
        val matched = findAttempt(staged)
        val classification = when {
            matched == null -> quarantine(UNMATCHED)
            matched.keyMismatch -> quarantine(KEY_MISMATCH)
            staged.conflictingFingerprint != null -> quarantine(FINGERPRINT_CONFLICT)
            else -> classify(tx, matched.attempt)
        }
        val flag = classification.status == QUARANTINED && classification.reason != UNSUPPORTED_STATUS
        val link = matched?.attempt?.let { AttemptLink(requireNotNull(it.id), it.subscriptionId, it.contractId) }
        if (flag && link != null) flagManualReview(link)
        if (classification.reason == KEY_MISMATCH) doubleApproval(id, tx, requireNotNull(matched).attempt)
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
                    Classification(PENDING_APPLY, UNKNOWN_CANCEL, refundId = refund?.id)
                }
            }

            PARTIAL_CANCELED -> quarantine(PARTIAL_CANCEL)

            else -> quarantine(UNSUPPORTED_STATUS)
        }
    }

    private fun findAttempt(staged: StagedTransaction): MatchedAttempt? {
        val tx = staged.transaction
        val id = tx.orderId?.let { repository.findAttemptIdByOrderId(staged.scope, it) } ?: return null
        val byPayment = tx.paymentKey?.let { repository.findAttemptIdByPaymentKey(staged.scope, it) }
        val attempt = requireNotNull(attempts.findById(id))
        val mismatch = (byPayment != null && byPayment != id) ||
            (tx.paymentKey != null && attempt.paymentKey != null && tx.paymentKey != attempt.paymentKey)
        return MatchedAttempt(attempt, keyMismatch = mismatch)
    }

    private class MatchedAttempt(val attempt: PaymentAttempt, val keyMismatch: Boolean)

    private fun flagManualReview(link: AttemptLink) {
        subscriptions.findByIdForUpdate(link.subscriptionId)
        val attempt = requireNotNull(attempts.findByIdForUpdate(link.attemptId))
        if (attempt.requiresManualReview) return
        attempt.flagManualReview()
        attempts.save(attempt)
    }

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
