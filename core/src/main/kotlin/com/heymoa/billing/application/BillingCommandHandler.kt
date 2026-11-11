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
import java.time.Instant

/**
 * 결제 명령들이 공유하는 앞부분 — 잠금 순서(contract.md 「잠금 순서」)와 requestKey 멱등 기록.
 *
 * 명령 TX 는 **workspace 행 → ADMIN 확인 → 집행 대상 확인 → root `FOR UPDATE`** 순서로 잠근다. workspace 잠금이 같은 공간의 명령과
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

    /** workspace 를 잠그고 지금 ADMIN 이며 집행 대상인지 본다. root 는 아직 잠그지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun lockAsAdmin(workspaceId: String, userId: String): Workspace {
        val workspace = workspaceMemberChangeHandler.lock(workspaceId)
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        if (!properties.enforces(workspaceId)) throw BillingNotAvailableException()
        return workspace
    }

    /** [lockAsAdmin] 뒤에 root 를 잠근다. 없으면 null — 조회·취소는 root 를 만들지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun lockRoot(workspaceId: String): Subscription? = subscriptions.findByWorkspaceIdForUpdate(workspaceId)

    /**
     * 구매를 시작할 때만 root 를 만든다. root INSERT(FREE) → contract INSERT → root 의 계약 포인터 UPDATE 가 한 TX 다.
     * contract 의 PG 는 서버 설정(`billing.default-provider`)이, 상점 범위는 그 PG 어댑터가 정한다(브라우저가 고르지 않는다). 새 행은 이 TX 만 보므로 따로 잠그지 않아도 된다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun lockOrOpenRoot(workspace: Workspace): Subscription {
        val workspaceId = requireNotNull(workspace.id)
        subscriptions.findByWorkspaceIdForUpdate(workspaceId)?.let { return it }
        // 상점은 고른 PG 어댑터의 자격증명이 정한다. 어댑터가 없거나 상점을 선언하지 않았으면 구매를 시작하지 않는다
        val scope = registry.contractScopeFor(properties.defaultProvider) ?: throw BillingNotAvailableException()
        val opened = subscriptions.save(Subscription.open(workspaceId, workspace.name))
        val contract = contracts.save(Contract.connect(requireNotNull(opened.id), scope))
        val root = subscriptions.save(opened.apply { connectContract(requireNotNull(contract.id)) })
        log.info(
            "결제 구독 root 생성 완료: workspaceId={}, subscriptionId={}, provider={}",
            workspaceId,
            root.id,
            scope.provider,
        )
        return root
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
        return requireNotNull(previous.resultId) { "결과 없이 끝난 명령입니다: commandId=${previous.id}" }
    }

    /** 명령 TX 안에서 결과와 함께 한 번에 남긴다. 그래서 PROCESSING 인 기록은 밖에서 보이지 않는다. */
    fun record(
        userId: String,
        subscriptionId: String,
        operation: BillingOperation,
        requestKey: String,
        fingerprint: ByteArray,
        resultKind: String,
        resultId: String,
        now: Instant,
    ) {
        val command = BillingCommand.start(subscriptionId, userId, operation, requestKey, fingerprint)
        command.complete(resultKind, resultId, mapOf("${resultKind.lowercase()}Id" to resultId), now)
        commands.save(command)
    }

    companion object {
        /** 요청 본문의 지문. 키·값을 구분자로 이어 해시한다 — 같은 본문이면 같은 값이다. */
        fun fingerprint(vararg parts: Any?): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray())
    }
}
