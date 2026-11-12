package com.heymoa.billing.application

import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.SetupStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * 집힌(claim) 등록 하나의 카드 등록 확인을 실행한다(D04 5번 — 「발급」이 아니라 브라우저가 가져온 빌링키의 PG 조회). **TX 밖에서 부른다.**
 * 「전송 기록 TX → PG 조회 → 결과 TX」로 나눠 HTTP 동안 잠금을 쥐지 않는다. 확인은 읽기라 결과 불명 뒤 다시 집힌 등록도 그대로 다시
 * 조회한다(재전송 기한이 없다). 몇 번까지 다시 보는지는 결과 TX 의 복구 한도가 정한다.
 * 한 번도 안 보낸 확인은 그 사이 청구가 중단됐으면(등록자 이탈·공간 삭제) 보내지 않고 CANCELED(`CHARGE_HALTED`)로 닫는다.
 */
@Component
class IssueBillingKeyHandler(
    private val setups: SetupRepository,
    private val subscriptions: SubscriptionRepository,
    private val contracts: ContractRepository,
    private val registry: BillingProviderRegistry,
    private val secrets: BillingSecretPort,
    private val results: ApplyIssueResultHandler,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun issue(claimed: Setup, clock: Clock) {
        val setupId = requireNotNull(claimed.id)
        val scope = requireNotNull(contracts.findById(claimed.contractId)).scope
        val dispatched = transactionTemplate.execute {
            // root → setup 순서로 잠가 청구 중단(이탈·삭제)과 선형화한다
            val root = requireNotNull(subscriptions.findByIdForUpdate(claimed.subscriptionId))
            val setup = setups.findByIdForUpdate(setupId)
                ?.takeIf { it.claimGeneration == claimed.claimGeneration }
                ?: return@execute null // 다른 작업자가 다시 집었다
            if (setup.status == SetupStatus.ISSUING && setup.firstDispatchedAt == null &&
                root.haltedSince(setup.chargeGenerationSnapshot)
            ) {
                setups.save(setup.apply { cancelUndispatched(ChargeAttemptHandler.CHARGE_HALTED) })
                log.info("결제 카드 발급 전송 중단 완료: setupId={}, reason={}", setupId, ChargeAttemptHandler.CHARGE_HALTED)
                return@execute null
            }
            setups.save(setup.apply { recordDispatch(clock.instant()) })
        } ?: return
        val returnedKey = secrets.decrypt(requireNotNull(dispatched.returnedKeyCiphertext) { "확인할 키가 없습니다: $setupId" })
        val result = registry.portFor(scope).verifyRegistration(
            VerifyRegistrationRequest(scope, returnedKey, dispatched.providerCustomerKey),
        )
        results.apply(setupId, claimed.claimGeneration, returnedKey, result, clock.instant())
    }
}
