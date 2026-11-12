package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/**
 * 빌링키 삭제(APP-1559). 「의도 기록 → PG 삭제(TX 밖) → 성공하면 암호문 삭제」로 나눈다. **거래 기록(승인·환불 행)은 지우지 않는다.**
 *
 * - [request]: 구독이 끝났거나(기간 만료·미납·환불) 청구가 멈춘(결제자 이탈·강등·공간 삭제) 결과 TX, 사용자의 수단 삭제 명령이 같은 TX 에서
 *   남긴다. ACTIVE 수단은 REVOKED 로 내려 더 청구하지 않는다
 * - [deleteDue]: 복구 tick 이 부른다(공간별 집행 여부와 무관하다 — 공간이 지워졌거나 목록에서 빠져도 키는 지운다). root → method 를 잠그고
 *   **미정산 승인·환불이 없을 때만** 보낸다(아직 안 보냈거나 「보내지 못했음」으로 돌아온 승인을 보낼 때 빌링키가 필요하다). 성공 결과 TX 가 암호문을 비우고, 결과를
 *   모르면 다음 시각으로 미룬다. 지우기는 멱등이라 다시 보내도 효과가 겹치지 않는다. `recovery-claim-limit` 번 보내고도 모르면
 *   `key_deletion_manual_review` 를 세워 후보에서 빼고 WARN 한 줄을 남긴다(자동으로 다시 보내지 않는다)
 * - **같은 키를 여러 수단이 가리킬 수 있다**(D04 6번 — 같은 카드는 같은 키). 보내기 직전(root → method 잠금 아래) 같은 상점·같은 키의
 *   ACTIVE 수단이 어느 root 에든 있으면 PG 에서 지우지 않고 이 수단의 의도만 닫는다(암호문 삭제). 그 키를 가져온 등록이 확인 중이면
 *   다음 시각으로 미룬다 — 확정되면 다음 번에 닫고, 거절·종결되면 지운다
 * - 로그에 빌링키를 남기지 않는다(어댑터의 경계 로그는 경로 템플릿만 싣는다)
 */
@Component
class BillingKeyDeletionHandler(
    private val subscriptions: SubscriptionRepository,
    private val methods: PaymentMethodRepository,
    private val setups: SetupRepository,
    private val attempts: PaymentAttemptRepository,
    private val registry: BillingProviderRegistry,
    private val secrets: BillingSecretPort,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** root 를 잠근 TX 안에서 부른다. 키가 남은 수단마다 삭제 의도를 남긴다. 남긴 수를 돌려준다. */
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

    /** 삭제 대기 수단을 지운다. **TX 밖에서 부른다.** 지운 수를 돌려준다. */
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
            // 한도까지 보내고도 결과를 모른다(이미 지운 키에 PG 가 4xx 로 답하는 경우 등). 자동 재시도를 멈추고 사람이 본다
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
            // 다른 수단(다른 공간·다시 등록한 카드)이 같은 키로 살아 있다. 지우면 그 수단의 청구가 막힌다
            if (methods.existsActiveByScopeAndFingerprint(method.scope, method.billingKeyFingerprint)) {
                methods.save(method.apply { keyDeleted() })
                log.info(
                    "결제 빌링키 삭제 건너뜀: subscriptionId={}, methodId={}, reason=key_in_use",
                    subscriptionId,
                    methodId,
                )
                return@execute null
            }
            if (setups.existsInProgressByCallbackFingerprint(method.billingKeyFingerprint)) {
                methods.save(method.apply { postponeKeyDeletion(now + properties.unknownRecheck, sent = false) })
                return@execute null
            }
            // 리스처럼 미뤄 둔다 — 다른 작업자가 같은 키를 겹쳐 보내지 않게(겹쳐도 멱등이다)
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
