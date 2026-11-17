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

    @Transactional(propagation = Propagation.MANDATORY)
    fun lockAsAdmin(workspaceId: String, userId: String): Workspace {
        val workspace = workspaceMemberChangeHandler.lock(workspaceId)
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        return workspace
    }

    fun requireEnforced(workspaceId: String) {
        if (!registry.sellable(workspaceId)) throw BillingNotAvailableException()
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun lockRoot(workspaceId: String): Subscription? = subscriptions.findByWorkspaceIdForUpdate(workspaceId)

    @Transactional(propagation = Propagation.MANDATORY)
    fun lockOrOpenRoot(workspace: Workspace): Subscription {
        val workspaceId = requireNotNull(workspace.id)
        subscriptions.findByWorkspaceIdForUpdate(workspaceId)?.let { return it }
        val root = subscriptions.save(Subscription.open(workspaceId, workspace.name))
        log.info("결제 구독 root 생성 완료: workspaceId={}, subscriptionId={}", workspaceId, root.id)
        return root
    }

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
        fun fingerprint(vararg parts: Any?): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray())
    }
}
