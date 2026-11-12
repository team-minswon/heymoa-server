package com.heymoa.billing.application

import com.heymoa.billing.domain.Contract
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.PaymentMethod
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * 카드 등록 확인 결과 TX(D04 5번). 잠금은 root → setup → cycle 이다(workspace 를 나중에 잠그지 않는다).
 *
 * - Verified: PG 가 답한 키가 브라우저가 가져온 키와 **같을 때만** 확정한다(다르면 `REGISTRATION_MISMATCH` 거절). setup ISSUED + 수단
 *   ACTIVE(기존 ACTIVE 는 RETIRED 로 내리고 그 키의 삭제 의도를 남긴다 — V03 G2, 같은 키·같은 결제자의 ACTIVE 는 재사용). 구매면 첫 승인 A1 을
 *   PENDING 으로 만든다 — orderId·금액·수단 버전·customerKey·청구 세대를 여기서 고정한다. 청구가 중단됐으면(세대가 바뀜) A1 을 만들지 않는다
 * - **같은 원격 키를 여러 수단이 가리킬 수 있다**(D04 6번): 폐기한 수단의 키로 다시 등록해도, 다른 공간이 같은 카드를 등록해도 새 수단이다.
 *   PG 에서 키를 지우는 것은 그 키를 가리키는 살아 있는 수단이 없을 때만이다([BillingKeyDeletionHandler])
 * - Rejected·NotFound: ISSUE_REJECTED(가져온 키를 확정하지 않는다). Unknown: ISSUE_UNKNOWN 으로 두고 복구가 다시 확인한다. 복구 한도
 *   (`recovery-claim-limit`)에 닿으면 ISSUE_UNRECOVERABLE(수동 확인)이다
 * - 세대가 달라도 PG 가 확정한 사실(확인·거절)은 반영한다. 이미 끝난 등록이면 무효과로 끝낸다
 * - 등록을 연 뒤 청구가 멈췄거나(세대가 바뀜·새 권한 금지) 교체할 구독이 더는 유료가 아니면 확인을 ISSUED 로 남기되 새 수단을 ACTIVE 로
 *   두지 않고(옛 수단도 그대로) **같은 TX 에서** 그 수단의 빌링키 삭제 의도를 남긴다. 첫 승인도 만들지 않는다
 */
@Component
class ApplyIssueResultHandler(
    private val subscriptions: SubscriptionRepository,
    private val setups: SetupRepository,
    private val contracts: ContractRepository,
    private val cycles: CycleRepository,
    private val methods: PaymentMethodRepository,
    private val attempts: PaymentAttemptRepository,
    private val secrets: BillingSecretPort,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** [returnedKey] 는 확인을 보낸 키(브라우저가 가져온 값)다. */
    fun apply(
        setupId: String,
        claimGeneration: Long,
        returnedKey: SecretText,
        result: RegistrationLookupResult,
        now: Instant,
    ) {
        transactionTemplate.executeWithoutResult {
            // root 를 잠그기 전에는 등록 엔티티를 올리지 않는다 — 판단은 잠근 뒤 처음 읽은 상태로만 한다
            val subscriptionId = setups.findSubscriptionIdById(setupId) ?: return@executeWithoutResult
            val root = requireNotNull(subscriptions.findByIdForUpdate(subscriptionId))
            val setup = requireNotNull(setups.findByIdForUpdate(setupId))
            if (setup.status != SetupStatus.ISSUING && setup.status != SetupStatus.ISSUE_UNKNOWN) {
                log.info("결제 카드 발급 결과 무시: setupId={}, status={}", setupId, setup.status)
                return@executeWithoutResult
            }
            when (result) {
                // 브라우저를 거친 값은 PG 가 같은 키라고 답할 때만 믿는다
                is RegistrationLookupResult.Verified -> when {
                    result.billingKey != returnedKey -> rejected(setup, REGISTRATION_MISMATCH)

                    // 같은 키의 PG 삭제가 가는 중이거나 결과를 모른다. 확정하면 곧 지워질 키로 청구하게 되니 삭제 결과가 기록된 뒤 다시 확인한다
                    methods.existsKeyDeletionSentByScopeAndFingerprint(
                        requireNotNull(contracts.findById(setup.contractId)).scope,
                        secrets.digest(returnedKey.reveal()),
                    ) -> if (setup.claimGeneration == claimGeneration) {
                        deferred(setup, claimGeneration, now)
                    }

                    else -> issued(root, setup, returnedKey, result.maskedCard, now)
                }

                is RegistrationLookupResult.Rejected -> rejected(
                    setup,
                    ReceiveBillingCallbackService.sanitize(result.code),
                )

                RegistrationLookupResult.NotFound -> rejected(setup, REGISTRATION_NOT_FOUND)

                is RegistrationLookupResult.Unknown -> if (setup.claimGeneration == claimGeneration) {
                    unknown(setup, claimGeneration, result.reason, now)
                }
            }
        }
    }

    private fun rejected(setup: Setup, code: String) {
        setups.save(setup.apply { issueRejected(code) })
        log.info("결제 카드 발급 거절 반영 완료: setupId={}, errorCode={}", setup.id, setup.failureCode)
    }

    private fun unknown(setup: Setup, claimGeneration: Long, reason: ProviderUnknownReason, now: Instant) {
        if (recheckLater(setup, claimGeneration, now)) {
            log.warn("결제 카드 발급 결과 불명: setupId={}, attempt={}, reason={}", setup.id, claimGeneration, reason)
        }
    }

    /** 결과 불명과 같은 길로 미룬다. 삭제 worker 는 이 등록이 확인 중인 동안 그 키를 다시 보내지 않는다. */
    private fun deferred(setup: Setup, claimGeneration: Long, now: Instant) {
        if (recheckLater(setup, claimGeneration, now)) {
            log.info("결제 카드 발급 확정 미룸: setupId={}, attempt={}, reason=key_deletion_in_flight", setup.id, claimGeneration)
        }
    }

    /** ISSUE_UNKNOWN 으로 두고 복구 tick 이 다시 확인하게 한다. 확인은 읽기라 몇 번이든 다시 하지만, 한도까지 모르면 사람이 PG 화면에서 그 키를 본다. */
    private fun recheckLater(setup: Setup, claimGeneration: Long, now: Instant): Boolean {
        if (claimGeneration >= properties.recoveryClaimLimit) {
            setups.save(markUnrecoverable(setup, now))
            log.warn("결제 카드 발급 복구 중단: setupId={}, reason=recovery_exhausted", setup.id)
            return false
        }
        setups.save(setup.apply { issueUnknown(now + properties.recheckAfter(claimGeneration)) })
        return true
    }

    private fun issued(
        root: Subscription,
        setup: Setup,
        billingKey: SecretText,
        maskedCard: MaskedCard?,
        now: Instant,
    ) {
        val contract = requireNotNull(contracts.findById(setup.contractId))
        val fingerprint = secrets.digest(billingKey.reveal())
        // 같은 키·같은 결제자로 다시 등록한 지금 카드는 그대로 쓴다(새 버전을 만들지 않는다)
        val existing = methods.findActiveBySubscriptionId(setup.subscriptionId)?.takeIf {
            it.contractId == contract.id && it.payerUserId == setup.actorUserId &&
                it.billingKeyFingerprint.contentEquals(fingerprint)
        }
        // 등록을 연 뒤 청구가 멈췄거나(이탈·강등·공간 삭제) 교체할 구독이 끝났다. 확인은 사실이니 남기되 쓰지 않고 지운다
        val stale = root.haltedSince(setup.chargeGenerationSnapshot) ||
            (setup.purpose == SetupPurpose.REPLACE && root.status != SubscriptionStatus.ACTIVE)
        val method = when {
            existing != null -> existing

            stale -> methods.save(
                candidateOf(contract, setup, billingKey, maskedCard, fingerprint, now).apply {
                    requestKeyDeletion(now)
                },
            )

            else -> newMethod(contract, setup, billingKey, maskedCard, fingerprint, now)
        }
        setups.save(setup.apply { issued(requireNotNull(method.id), now) })
        if (stale) {
            log.info(
                "결제 카드 발급 늦은 결과 삭제 예약 완료: setupId={}, methodId={}, subscriptionStatus={}",
                setup.id,
                method.id,
                root.status,
            )
            return
        }
        log.info("결제 카드 발급 반영 완료: setupId={}, methodId={}", setup.id, method.id)
        setup.purchaseCycleId?.let { prepareFirstCharge(root, setup, it, method, now) }
    }

    private fun newMethod(
        contract: Contract,
        setup: Setup,
        billingKey: SecretText,
        maskedCard: MaskedCard?,
        fingerprint: ByteArray,
        now: Instant,
    ): PaymentMethod {
        // ACTIVE 는 root 당 하나다(부분 UNIQUE). 옛것을 먼저 내보내고 새것을 넣는다. 물러난 카드의 키도 지운다(V03 G2) — 새 카드가 같은
        // 키면 삭제 worker 가 살아 있는 수단을 보고 지우지 않는다
        methods.findActiveBySubscriptionId(setup.subscriptionId)?.let { old ->
            methods.save(old.apply { retire() }.apply { requestKeyDeletion(now) })
            log.info(
                "결제 빌링키 삭제 예약 완료: subscriptionId={}, count={}, reason={}",
                setup.subscriptionId,
                1,
                "replaced",
            )
        }
        return methods.save(candidateOf(contract, setup, billingKey, maskedCard, fingerprint, now).apply { activate() })
    }

    private fun candidateOf(
        contract: Contract,
        setup: Setup,
        billingKey: SecretText,
        maskedCard: MaskedCard?,
        fingerprint: ByteArray,
        now: Instant,
    ): PaymentMethod = PaymentMethod.candidate(
        contract = contract,
        payerUserId = setup.actorUserId,
        methodVersion = methods.maxMethodVersion(setup.subscriptionId) + 1,
        providerCustomerKey = setup.providerCustomerKey,
        billingKeyCiphertext = secrets.encrypt(billingKey),
        billingKeyFingerprint = fingerprint,
        encryptionKeyVersion = secrets.keyVersion,
        consentVersion = setup.plan.agreementVersion,
        consentedAt = setup.createdAt ?: now,
        maskedCard = maskedCard,
    )

    private fun prepareFirstCharge(
        root: Subscription,
        setup: Setup,
        cycleId: String,
        method: PaymentMethod,
        now: Instant,
    ) {
        val cycle = requireNotNull(cycles.findByIdForUpdate(cycleId))
        val tried = attempts.findAllByCycleId(cycleId)
        val skip = when {
            root.chargeGeneration != setup.chargeGenerationSnapshot || !root.acceptNewGrants -> "charges_halted"
            cycle.status != CycleStatus.OPEN -> "cycle_closed"
            tried.any { it.status.holdsEffectSlot } -> "slot_taken"
            else -> null
        }
        if (skip != null) {
            log.info("결제 첫 승인 건너뜀: setupId={}, cycleId={}, reason={}", setup.id, cycleId, skip)
            return
        }
        val attempt = attempts.save(
            PaymentAttempt.prepare(
                cycle = cycle,
                method = method,
                attemptNumber = (tried.maxOfOrNull { it.attemptNumber } ?: 0) + 1,
                orderId = newOrderId(),
                orderName = properties.plan.orderName,
                chargeGeneration = root.chargeGeneration,
                runAt = now,
            ),
        )
        log.info("결제 첫 승인 예약 완료: setupId={}, cycleId={}, attemptId={}", setup.id, cycleId, attempt.id)
    }

    // ISSUING → ISSUE_UNRECOVERABLE 은 전이표에 없다. 결과 불명을 거쳐 닫는다
    private fun markUnrecoverable(setup: Setup, now: Instant): Setup = setup.apply {
        if (status == SetupStatus.ISSUING) issueUnknown(now)
        unrecoverable()
    }

    companion object {
        /** PG 가 답한 키가 브라우저가 가져온 키와 다르다. */
        const val REGISTRATION_MISMATCH = "REGISTRATION_MISMATCH"

        /** PG 에 브라우저가 가져온 키가 없다. */
        const val REGISTRATION_NOT_FOUND = "REGISTRATION_NOT_FOUND"
    }
}
