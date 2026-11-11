package com.heymoa.billing.application

import com.heymoa.billing.domain.Contract
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.MethodStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.PaymentMethod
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
 * 빌링키 발급 결과 TX. 잠금은 root → setup → cycle 이다(workspace 를 나중에 잠그지 않는다).
 *
 * - Issued: setup ISSUED + 수단 ACTIVE(기존 ACTIVE 는 RETIRED, 같은 지문·같은 등록자의 ACTIVE 는 재사용). 구매면 첫 승인 A1 을 PENDING 으로
 *   만든다 — orderId·멱등키·금액·수단 버전·customerKey·청구 세대를 여기서 고정한다. 청구가 중단됐으면(세대가 바뀜) A1 을 만들지 않는다
 * - Rejected: ISSUE_REJECTED. Unknown: ISSUE_UNKNOWN(이 등록으로 승인 시도를 만들지 않는다)
 * - 세대가 달라도 PG 가 확정한 사실(발급·거절)은 반영한다. 이미 끝난 등록이면 무효과로 끝낸다
 * - 등록을 연 뒤 청구가 멈췄거나(세대가 바뀜·새 권한 금지) 교체할 구독이 더는 유료가 아니면 발급을 ISSUED 로 남기되 새 수단을 ACTIVE 로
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
    private val registry: BillingProviderRegistry,
    private val secrets: BillingSecretPort,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun apply(setupId: String, claimGeneration: Long, result: IssueBillingKeyResult, now: Instant) {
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
                is IssueBillingKeyResult.Issued -> issued(root, setup, result, now)

                is IssueBillingKeyResult.Rejected -> {
                    setups.save(setup.apply { issueRejected(ReceiveBillingCallbackService.sanitize(result.code)) })
                    log.info("결제 카드 발급 거절 반영 완료: setupId={}, errorCode={}", setupId, setup.failureCode)
                }

                is IssueBillingKeyResult.Unknown -> if (setup.claimGeneration == claimGeneration) {
                    setups.save(setup.apply { issueUnknown(now + properties.recheckAfter(claimGeneration)) })
                    log.warn(
                        "결제 카드 발급 결과 불명: setupId={}, attempt={}, reason={}",
                        setupId,
                        claimGeneration,
                        result.reason,
                    )
                }
            }
        }
    }

    /** 재전송 기한이 지나 더 보낼 수 없고 발급 조회도 없다. 원격 고아 가능성을 남긴 채 닫는다. */
    fun giveUp(setupId: String, claimGeneration: Long, now: Instant) {
        transactionTemplate.executeWithoutResult {
            val setup = setups.findByIdForUpdate(setupId) ?: return@executeWithoutResult
            if (setup.claimGeneration != claimGeneration) return@executeWithoutResult
            if (setup.status != SetupStatus.ISSUING && setup.status != SetupStatus.ISSUE_UNKNOWN) {
                return@executeWithoutResult
            }
            setups.save(markUnrecoverable(setup, now))
            log.warn("결제 카드 발급 복구 중단: setupId={}, reason=resend_window_closed", setupId)
        }
    }

    private fun issued(root: Subscription, setup: Setup, result: IssueBillingKeyResult.Issued, now: Instant) {
        val contract = requireNotNull(contracts.findById(setup.contractId))
        val fingerprint = secrets.digest(result.billingKey.reveal())
        val existing = methods.findByScopeAndFingerprint(contract.scope, fingerprint)
        // 등록을 연 뒤 청구가 멈췄거나(이탈·강등·공간 삭제) 교체할 구독이 끝났다. 발급은 사실이니 남기되 쓰지 않고 지운다
        val stale = root.haltedSince(setup.chargeGenerationSnapshot) ||
            (
                setup.purpose == SetupPurpose.REPLACE && root.status != SubscriptionStatus.ACTIVE &&
                    root.status != SubscriptionStatus.PAST_DUE
                )
        val method = when {
            existing == null && stale -> methods.save(
                candidateOf(contract, setup, result, fingerprint, now).apply { requestKeyDeletion(now) },
            )

            existing == null -> newMethod(contract, setup, result, fingerprint, now)

            existing.subscriptionId == root.id &&
                existing.status == MethodStatus.ACTIVE &&
                existing.payerUserId == setup.actorUserId -> existing

            else -> {
                // 다른 root·계약·등록자의 같은 원격 키는 임의로 합치지 않고 격리한다
                setups.save(markUnrecoverable(setup, now))
                log.warn("결제 수단 지문 충돌 격리: setupId={}, methodId={}", setup.id, existing.id)
                return
            }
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
        result: IssueBillingKeyResult.Issued,
        fingerprint: ByteArray,
        now: Instant,
    ): PaymentMethod {
        // ACTIVE 는 root 당 하나다(부분 UNIQUE). 옛것을 먼저 내보내고 새것을 넣는다
        methods.findActiveBySubscriptionId(setup.subscriptionId)?.let { methods.save(it.apply { retire() }) }
        return methods.save(candidateOf(contract, setup, result, fingerprint, now).apply { activate() })
    }

    private fun candidateOf(
        contract: Contract,
        setup: Setup,
        result: IssueBillingKeyResult.Issued,
        fingerprint: ByteArray,
        now: Instant,
    ): PaymentMethod = PaymentMethod.candidate(
        contract = contract,
        payerUserId = setup.actorUserId,
        methodVersion = methods.maxMethodVersion(setup.subscriptionId) + 1,
        providerCustomerKey = result.customerKey ?: setup.providerCustomerKey,
        billingKeyCiphertext = secrets.encrypt(result.billingKey),
        billingKeyFingerprint = fingerprint,
        encryptionKeyVersion = secrets.keyVersion,
        consentVersion = setup.plan.agreementVersion,
        consentedAt = setup.createdAt ?: now,
        maskedCard = result.maskedCard,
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
                idempotencyKey = newIdempotencyKey(),
                orderName = properties.plan.orderName,
                chargeGeneration = root.chargeGeneration,
                requestContractVersion = registry.portFor(method.scope).requestContractVersion,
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
}
