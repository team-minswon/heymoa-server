package com.heymoa.billing.application

import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.application.event.NotificationRequested
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.application.event.WorkspaceMemberRoleChangedEvent
import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class HaltBillingOnResponsibleLeft(
    private val subscriptions: SubscriptionRepository,
    private val methods: PaymentMethodRepository,
    private val setups: SetupRepository,
    private val keyDeletion: BillingKeyDeletionHandler,
    private val members: WorkspaceMemberRepository,
    private val workspaces: WorkspaceRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun on(event: WorkspaceMembershipEndedEvent) = halt(
        event.workspaceId,
        event.userId,
        deleted = event.cause == WorkspaceMembershipEndedEvent.Cause.WORKSPACE_DELETED,
        reason = event.cause.name.lowercase(),
    )

    @EventListener
    fun on(event: WorkspaceMemberRoleChangedEvent) {
        if (event.previousRole != WorkspaceMemberRole.ADMIN || event.role == WorkspaceMemberRole.ADMIN) return
        halt(event.workspaceId, event.userId, deleted = false, reason = "demoted")
    }

    private fun halt(workspaceId: String, userId: String, deleted: Boolean, reason: String) {
        val root = subscriptions.findByWorkspaceIdForUpdate(workspaceId) ?: return
        val subscriptionId = requireNotNull(root.id)
        val setup = setups.findInProgressBySubscriptionId(subscriptionId)?.id?.let(setups::findByIdForUpdate)
        val payerLeft = methods.findActiveBySubscriptionId(subscriptionId)?.payerUserId == userId
        val halt = if (deleted) root.acceptNewGrants else payerLeft
        if (!halt) {
            if (setup != null && setup.actorUserId == userId && setup.status.closableBeforeStart) {
                setups.save(setup.apply { cancel(RESPONSIBLE_LEFT) })
                log.info(
                    "결제 등록 닫기 완료: workspaceId={}, targetUserId={}, setupId={}, reason={}",
                    workspaceId,
                    userId,
                    setup.id,
                    reason,
                )
            }
            return
        }
        subscriptions.save(root.apply { haltCharges(denyNewGrants = deleted) })
        if (payerLeft || deleted) keyDeletion.request(subscriptionId, reason, clock.instant())
        if (payerLeft && !deleted && root.status == SubscriptionStatus.ACTIVE) notifyBillingStopped(root, userId)
        if (setup != null && setup.status.closableBeforeStart) {
            setups.save(setup.apply { cancel(RESPONSIBLE_LEFT) })
        }
        log.info(
            "결제 청구 중단 완료: workspaceId={}, targetUserId={}, reason={}, chargeGeneration={}",
            workspaceId,
            userId,
            reason,
            root.chargeGeneration,
        )
    }

    private fun notifyBillingStopped(root: Subscription, leftUserId: String) {
        val subscriptionId = requireNotNull(root.id)
        val workspaceName = workspaces.findById(root.workspaceId)?.name
        members.findAllByWorkspaceId(root.workspaceId)
            .filter { it.role == WorkspaceMemberRole.ADMIN && it.userId != leftUserId }
            .forEach {
                eventPublisher.publishEvent(
                    NotificationRequested(
                        kind = BILLING_STOPPED_NOTIFICATION,
                        recipientUserId = it.userId,
                        resourceId = subscriptionId,
                        payload = mapOf("workspaceId" to root.workspaceId, "workspaceName" to workspaceName),
                        workspaceId = root.workspaceId,
                        dedupeKey = "$BILLING_STOPPED_NOTIFICATION:$subscriptionId:${root.chargeGeneration}",
                    ),
                )
            }
    }

    companion object {
        const val RESPONSIBLE_LEFT = "RESPONSIBLE_LEFT"

        private const val BILLING_STOPPED_NOTIFICATION = "SUBSCRIPTION_BILLING_STOPPED"
    }
}
