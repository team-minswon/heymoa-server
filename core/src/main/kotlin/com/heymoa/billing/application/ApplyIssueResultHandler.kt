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
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * 빌키 발급 결과 TX(APP-1600). 카드 제출이 TX 밖에서 발급을 부른 뒤 부른다. 잠금은 root → setup → cycle 이다(workspace 를 나중에 잠그지 않는다).
 *
 * - Issued: setup ISSUED + 수단 ACTIVE(기존 ACTIVE 는 RETIRED 로 내리고 그 키의 삭제 의도를 남긴다 — V03 G2). 수단마다 자기 빌키다(발급할 때마다
 *   새 키). 구매면 첫 승인 A1 을 PENDING 으로 만든다 — orderId·금액·수단 버전·청구 세대를 여기서 고정하고, 이 TX 가 커밋된 뒤 실행 tick 을
 *   한 번 깨운다([BillingExecuteWakePort]). 보내는 것은 그 tick 이다. 미납 유예(PAST_DUE) 중의 카드 등록(REPLACE)이면 열린 갱신 cycle 에 같은 식으로
 *   새 시도를 만들어 바로 다시 청구한다(APP-1623) — 승인되면 원래 예정 기간으로 ACTIVE 가 된다
 * - Rejected: ISSUE_REJECTED(정제한 코드). 사용자는 새 등록부터 한다
 * - Unknown: ISSUE_UNKNOWN 으로 닫는다. 다시 보내지 않는다 — 카드 정보를 보관하지 않아 재전송할 수 없고 발급된 빌키를 다시 읽을 길이 없다
 * - 선점한 setup 이 그 사이 닫혔으면(리스가 지나 복구가 ISSUE_UNKNOWN 으로 닫음) 무효과로 끝낸다
 * - 등록을 연 뒤 청구가 멈췄거나(세대가 바뀜·새 권한 금지) 교체할 구독이 더는 유료가 아니거나 등록자가 그 공간의 ADMIN 이 아니게 됐으면
 *   setup 은 ISSUED 로 남기되 새 수단을 ACTIVE 로 두지 않고(옛 수단도 그대로) **같은 TX 에서** 그 수단의 빌링키 삭제 의도를 남긴다.
 *   첫 승인도 만들지 않는다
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
    private val executeWake: BillingExecuteWakePort,
    private val access: WorkspaceAccessHandler,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun apply(setupId: String, result: BillingKeyIssueResult, now: Instant) {
        transactionTemplate.executeWithoutResult {
            // root 를 잠그기 전에는 등록 엔티티를 올리지 않는다 — 판단은 잠근 뒤 처음 읽은 상태로만 한다
            val subscriptionId = setups.findSubscriptionIdById(setupId) ?: return@executeWithoutResult
            val root = requireNotNull(subscriptions.findByIdForUpdate(subscriptionId))
            val setup = requireNotNull(setups.findByIdForUpdate(setupId))
            if (setup.status != SetupStatus.ISSUING) {
                log.info("결제 카드 발급 결과 무시: setupId={}, status={}", setupId, setup.status)
                return@executeWithoutResult
            }
            when (result) {
                is BillingKeyIssueResult.Issued -> issued(root, setup, result.billingKey, result.maskedCard, now)

                is BillingKeyIssueResult.Rejected -> {
                    setups.save(setup.apply { issueRejected(sanitizeProviderCode(result.code)) })
                    log.info("결제 카드 발급 거절 반영 완료: setupId={}, errorCode={}", setup.id, setup.failureCode)
                }

                is BillingKeyIssueResult.Unknown -> {
                    setups.save(setup.apply { issueUnknown() })
                    log.warn("결제 카드 발급 결과 불명: setupId={}, reason={}", setup.id, result.reason)
                }
            }
        }
    }

    private fun issued(
        root: Subscription,
        setup: Setup,
        billingKey: SecretText,
        maskedCard: MaskedCard?,
        now: Instant,
    ) {
        val contract = requireNotNull(contracts.findById(setup.contractId))
        // 등록을 연 뒤 청구가 멈췄거나(결제자 이탈·강등·공간 삭제) 교체할 구독이 끝났거나 등록자가 더는 ADMIN 이 아니다(떠난 사람의 카드로
        // 청구하지 않는다). 확인은 사실이니 남기되 쓰지 않고 지운다. 등록자 이탈은 root 를 잠그지 않을 수 있어 잠근 뒤 멤버십을 다시 읽는다 —
        // 이탈이 이 TX 뒤에 커밋되면 이탈 리스너가 root 잠금 뒤 새 ACTIVE 수단의 결제자로 보고 청구를 멈춘다
        val stale = root.haltedSince(setup.chargeGenerationSnapshot) ||
            (setup.purpose == SetupPurpose.REPLACE && root.status !in REPLACEABLE) ||
            !access.isAdmin(root.workspaceId, setup.actorUserId)
        val method = if (stale) {
            methods.save(candidateOf(contract, setup, billingKey, maskedCard, now).apply { requestKeyDeletion(now) })
        } else {
            newMethod(contract, setup, billingKey, maskedCard, now)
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
        val pastDue = root.status == SubscriptionStatus.PAST_DUE
        val chargeCycleId = setup.purchaseCycleId
            ?: cycles.findOpenBySubscriptionId(setup.subscriptionId)?.id?.takeIf { pastDue }
        chargeCycleId?.let { prepareFirstCharge(root, setup, it, method, now) }
    }

    private fun newMethod(
        contract: Contract,
        setup: Setup,
        billingKey: SecretText,
        maskedCard: MaskedCard?,
        now: Instant,
    ): PaymentMethod {
        // ACTIVE 는 root 당 하나다(부분 UNIQUE). 옛것을 먼저 내보내고 새것을 넣는다. 물러난 카드의 키도 지운다(V03 G2)
        methods.findActiveBySubscriptionId(setup.subscriptionId)?.let { old ->
            methods.save(old.apply { retire() }.apply { requestKeyDeletion(now) })
            log.info(
                "결제 빌링키 삭제 예약 완료: subscriptionId={}, count={}, reason={}",
                setup.subscriptionId,
                1,
                "replaced",
            )
        }
        return methods.save(candidateOf(contract, setup, billingKey, maskedCard, now).apply { activate() })
    }

    private fun candidateOf(
        contract: Contract,
        setup: Setup,
        billingKey: SecretText,
        maskedCard: MaskedCard?,
        now: Instant,
    ): PaymentMethod = PaymentMethod.candidate(
        contract = contract,
        payerUserId = setup.actorUserId,
        methodVersion = methods.maxMethodVersion(setup.subscriptionId) + 1,
        billingKeyCiphertext = secrets.encrypt(billingKey),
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
        log.info(
            "결제 첫 승인 예약 완료: setupId={}, cycleId={}, attemptId={}, kind={}",
            setup.id,
            cycleId,
            attempt.id,
            cycle.kind,
        )
        // 새 카드 청구가 같은 회차를 이어받는다. 예약된 자동 재시도는 지운다 — 이 청구가 다시 거절되면 거절 반영이 다시 예약한다
        if (root.autoRetryAt != null) subscriptions.save(root.apply { clearAutoRetry() })
        // 커밋 전에 깨우면 tick 이 이 시도를 못 본다
        afterCommit(executeWake::wake)
    }

    private companion object {
        /** 카드 교체를 반영하는 구독 상태. 미납 유예 중의 등록은 새 카드로 다시 청구한다. */
        val REPLACEABLE = setOf(SubscriptionStatus.ACTIVE, SubscriptionStatus.PAST_DUE)
    }
}
