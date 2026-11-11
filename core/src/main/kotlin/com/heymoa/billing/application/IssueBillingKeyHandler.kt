package com.heymoa.billing.application

import com.heymoa.billing.domain.Setup
import com.heymoa.shared.infra.BillingProperties
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * 집힌(claim) 등록 하나의 빌링키 발급을 실행한다. **TX 밖에서 부른다.** 「전송 기록 TX → PG 호출 → 결과 TX」로 나눠 HTTP 동안 잠금을 쥐지
 * 않는다. 결과 불명 뒤 다시 집힌 등록은 첫 전송의 **같은 멱등키**로만 다시 보내고, 재전송 기한이 지났거나 PG 가 재전송을 보장하지 않으면
 * 보내지 않는다(발급은 조회 API 가 없어 그때 ISSUE_UNRECOVERABLE 로 닫는다). 기한은 보내기 직전에 잠근 행·지금 시각으로 다시 본다.
 * 집행 대상이 아닌 공간이면 상태를 바꾸지 않고 보류한다 — 다시 집행 대상이 되면 이어 간다.
 */
@Component
class IssueBillingKeyHandler(
    private val setups: SetupRepository,
    private val subscriptions: SubscriptionRepository,
    private val contracts: ContractRepository,
    private val registry: BillingProviderRegistry,
    private val secrets: BillingSecretPort,
    private val results: ApplyIssueResultHandler,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    fun issue(claimed: Setup, clock: Clock) {
        val setupId = requireNotNull(claimed.id)
        val scope = requireNotNull(contracts.findById(claimed.contractId)).scope
        val port = registry.portFor(scope)
        val policy = port.retryPolicy(scope)
        var windowClosed = false
        val dispatched = transactionTemplate.execute {
            val setup = setups.findByIdForUpdate(setupId)
                ?.takeIf { it.claimGeneration == claimed.claimGeneration }
                ?: return@execute null // 다른 작업자가 다시 집었다
            val workspaceId = requireNotNull(subscriptions.findById(setup.subscriptionId)).workspaceId
            if (!properties.enforces(workspaceId)) return@execute null
            val now = clock.instant()
            windowClosed = !policy.mayResend(setup.firstDispatchedAt, setup.mutationRetryDeadline, now)
            if (windowClosed) return@execute null
            setup.recordDispatch(now, setup.issueIdempotencyKey ?: newIdempotencyKey(), policy.deadlineFor(now))
            setups.save(setup)
        }
        if (windowClosed) results.giveUp(setupId, claimed.claimGeneration, clock.instant())
        if (dispatched == null) return
        val result = port.issueBillingKey(
            IssueBillingKeyRequest(
                scope = scope,
                customerKey = dispatched.providerCustomerKey,
                authKey = dispatched.authKeyCiphertext?.let(secrets::decrypt),
                idempotencyKey = dispatched.issueIdempotencyKey,
            ),
        )
        results.apply(setupId, claimed.claimGeneration, result, clock.instant())
    }
}
