package com.heymoa.billing.application

import com.heymoa.billing.application.exception.BillingNotAvailableException
import com.heymoa.billing.application.exception.BillingRequestKeyConflictException
import com.heymoa.billing.domain.BillingCommand
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.Contract
import com.heymoa.billing.domain.Subscription
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.application.WorkspaceMemberChangeHandler
import com.heymoa.workspace.domain.Workspace
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest

/**
 * 결제 명령들이 공유하는 앞부분 — 잠금 순서(contract.md 「잠금 순서」)와 requestKey 멱등 기록.
 *
 * 명령 TX 는 **workspace 행 → ADMIN 확인 → root `FOR UPDATE`** 순서로 잠근다. 판매 가능 판정은 새 구매 시작([requireEnforced])만 본다 —
 * 해지·재개·카드 변경·등록 완료와 취소·카드 삭제는 목록에서 뺀 공간도 받는다(대상 행이 없으면 각자의 상태 오류). workspace 잠금이 같은 공간의 명령과
 * 멤버십 변경(나가기·강등·삭제)을 한 줄로 세우므로, 그 뒤의 root 생성·진행 중 등록 확인은 경합 없이 본다.
 */
@Component
class BillingCommandHandler(
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val subscriptions: SubscriptionRepository,
    private val contracts: ContractRepository,
    private val registry: BillingProviderRegistry,
    private val commands: BillingCommandRepository,
    private val properties: BillingProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** workspace 를 잠그고 지금 ADMIN 인지 본다. root 는 아직 잠그지 않는다. 집행 여부는 보지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun lockAsAdmin(workspaceId: String, userId: String): Workspace {
        val workspace = workspaceMemberChangeHandler.lock(workspaceId)
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        return workspace
    }

    /** 새 구매를 시작할 수 있는 공간인가([BillingProviderRegistry.sellable]). 아니면 403 `BILLING_NOT_AVAILABLE`. */
    fun requireEnforced(workspaceId: String) {
        if (!registry.sellable(workspaceId)) throw BillingNotAvailableException()
    }

    /** [lockAsAdmin] 뒤에 root 를 잠근다. 없으면 null — 조회·취소는 root 를 만들지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun lockRoot(workspaceId: String): Subscription? = subscriptions.findByWorkspaceIdForUpdate(workspaceId)

    /**
     * 구매 시작·첫 녹음(Free 사용량)이 root 를 만든다(FREE, **계약 없이**). 계약은 PG 가 필요한 구매를 시작할 때 [contractOf] 가 붙인다 —
     * PG 어댑터가 없어도 녹음은 막히지 않게(2026-11-11). 새 행은 이 TX 만 보므로 따로 잠그지 않아도 된다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun lockOrOpenRoot(workspace: Workspace): Subscription {
        val workspaceId = requireNotNull(workspace.id)
        subscriptions.findByWorkspaceIdForUpdate(workspaceId)?.let { return it }
        val root = subscriptions.save(Subscription.open(workspaceId, workspace.name))
        log.info("결제 구독 root 생성 완료: workspaceId={}, subscriptionId={}", workspaceId, root.id)
        return root
    }

    /**
     * 잠근 root 의 계약. 없으면 contract INSERT → root 의 계약 포인터 UPDATE 를 이 TX 에서 한다. PG 는 서버 설정(`billing.default-provider`)이,
     * 상점 범위는 그 PG 어댑터가 정한다(브라우저가 고르지 않는다). 어댑터가 없거나 상점을 선언하지 않았으면 구매를 시작하지 않는다.
     * [newPurchase] 면(부르는 쪽이 Free·종료이고 미정산이 없음을 확인했다) 붙은 계약의 상점·모드가 지금 어댑터와 다를 때 새 계약을 붙인다
     * (D04 8번 — 시험 공간을 TEST 로 확인한 뒤 LIVE 로 옮기는 길).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun contractOf(root: Subscription, newPurchase: Boolean): Contract {
        val current = root.activeContractId?.let { requireNotNull(contracts.findById(it)) }
        if (current != null && !newPurchase) return current
        val scope = registry.contractScopeFor(properties.defaultProvider)
        if (current != null && (scope == null || current.scope == scope)) return current
        if (scope == null) throw BillingNotAvailableException()
        val contract = contracts.save(Contract.connect(requireNotNull(root.id), scope))
        subscriptions.save(root.apply { connectContract(requireNotNull(contract.id)) })
        log.info(
            "결제 계약 연결 완료: workspaceId={}, subscriptionId={}, provider={}, previousContractId={}",
            root.workspaceId,
            root.id,
            scope.provider,
            current?.id,
        )
        return contract
    }

    /**
     * 같은 (행위자, root, 업무, requestKey) 의 앞 결과 id. 없으면 null. 같은 키에 다른 본문이면 409 다.
     * 부르는 쪽은 이미 현재 권한을 다시 확인한 뒤다(응답 재사용 전 권한 재검사).
     */
    fun replay(
        userId: String,
        subscriptionId: String,
        operation: BillingOperation,
        requestKey: String,
        fingerprint: ByteArray,
    ): String? {
        val previous = commands.find(userId, subscriptionId, operation, requestKey) ?: return null
        if (!previous.matches(fingerprint)) throw BillingRequestKeyConflictException()
        return previous.resultId
    }

    /**
     * 명령 TX 안에서 결과와 함께 한 번에 남긴다. 재생은 [resultId] 만 읽는다.
     */
    fun record(
        userId: String,
        subscriptionId: String,
        operation: BillingOperation,
        requestKey: String,
        fingerprint: ByteArray,
        resultId: String,
    ) {
        commands.save(BillingCommand.record(subscriptionId, userId, operation, requestKey, fingerprint, resultId))
    }

    companion object {
        /** 요청 본문의 지문. 키·값을 구분자로 이어 해시한다 — 같은 본문이면 같은 값이다. */
        fun fingerprint(vararg parts: Any?): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray())
    }
}
