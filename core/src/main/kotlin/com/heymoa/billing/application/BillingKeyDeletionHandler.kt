package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

@Component
class BillingKeyDeletionHandler(
    private val subscriptions: SubscriptionRepository,
    private val methods: PaymentMethodRepository,
    private val attempts: PaymentAttemptRepository,
    private val registry: BillingProviderRegistry,
    private val secrets: BillingSecretPort,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(propagation = Propagation.MANDATORY)
    fun request(subscriptionId: String, reason: String, now: Instant): Int {
        val requested = methods.findAllBySubscriptionId(subscriptionId)
            .filter { it.keyDeletionRequestedAt == null && it.billingKeyCiphertext != null }
            .onEach { methods.save(it.apply { requestKeyDeletion(now) }) }
            .size
        if (requested > 0) {
            log.info(
                "결제 빌링키 삭제 예약 완료: subscriptionId={}, count={}, reason={}",
                subscriptionId,
                requested,
                reason,
            )
        }
        return requested
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun requestFor(subscriptionId: String, methodId: String, reason: String, now: Instant): Int {
        val method = methods.findById(methodId)
            ?.takeIf {
                it.subscriptionId == subscriptionId && it.keyDeletionRequestedAt == null &&
                    it.billingKeyCiphertext != null
            }
            ?: return 0
        methods.save(method.apply { requestKeyDeletion(now) })
        log.info("결제 빌링키 삭제 예약 완료: subscriptionId={}, count={}, reason={}", subscriptionId, 1, reason)
        return 1
    }

    fun deleteDue(clock: Clock): Int = methods.findKeyDeletionDueIds(clock.instant(), properties.claimBatchSize)
        .count { id ->
            runCatching { delete(id, clock) }
                .onFailure { log.warn("결제 빌링키 삭제 실패: methodId={}, exception={}", id, it.javaClass.simpleName) }
                .getOrDefault(false)
        }

    private fun delete(methodId: String, clock: Clock): Boolean {
        val claimed = transactionTemplate.execute {
            val subscriptionId = methods.findById(methodId)?.subscriptionId ?: return@execute null
            requireNotNull(subscriptions.findByIdForUpdate(subscriptionId))
            val method = methods.findByIdForUpdate(methodId)?.takeIf { it.keyDeletionPending } ?: return@execute null
            val now = clock.instant()
            if (method.keyDeletionNextAt?.let { it > now } == true ||
                method.keyDeletionManualReview
            ) {
                return@execute null
            }
            if (method.keyDeletionAttempts >= properties.recoveryClaimLimit) {
                methods.save(method.apply { haltKeyDeletion() })
                log.warn(
                    "결제 빌링키 삭제 수동 확인 전환: subscriptionId={}, methodId={}, attempt={}",
                    subscriptionId,
                    methodId,
                    method.keyDeletionAttempts,
                )
                return@execute null
            }
            if (attempts.existsUnsettledBySubscriptionId(subscriptionId)) {
                methods.save(method.apply { postponeKeyDeletion(now + properties.unknownRecheck, sent = false) })
                return@execute null
            }
            methods.save(method.apply { postponeKeyDeletion(now + properties.lease, sent = true) })
        } ?: return false
        val billingKey = secrets.decrypt(requireNotNull(claimed.billingKeyCiphertext))
        val result = registry.portFor(
            claimed.scope,
        ).deleteBillingKey(DeleteBillingKeyRequest(claimed.scope, billingKey))
        return transactionTemplate.execute {
            requireNotNull(subscriptions.findByIdForUpdate(claimed.subscriptionId))
            val method = methods.findByIdForUpdate(methodId)?.takeIf { it.keyDeletionPending } ?: return@execute false
            when (result) {
                DeleteBillingKeyResult.Deleted -> {
                    methods.save(method.apply { keyDeleted() })
                    log.info("결제 빌링키 삭제 완료: subscriptionId={}, methodId={}", method.subscriptionId, methodId)
                    true
                }

                is DeleteBillingKeyResult.Unknown -> {
                    val next = clock.instant() + properties.recheckAfter(method.keyDeletionAttempts.toLong())
                    methods.save(method.apply { postponeKeyDeletion(next, sent = false) })
                    log.warn(
                        "결제 빌링키 삭제 결과 불명: methodId={}, attempt={}, reason={}",
                        methodId,
                        method.keyDeletionAttempts,
                        result.reason,
                    )
                    false
                }
            }
        } ?: false
    }
}
