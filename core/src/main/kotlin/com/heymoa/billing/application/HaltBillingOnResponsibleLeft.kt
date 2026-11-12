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

/**
 * 결제자(ACTIVE 수단의 payer)가 나가거나·추방되거나·탈퇴하거나·ADMIN 에서 강등되면 그 공간의 청구를 멈춘다 — 청구 세대를 올리고 자동
 * 갱신을 끄고 시작 전 등록을 닫는다. 공간 삭제면 결제자와 무관하게 새 권한 반영도 막는다. **이미 커밋된 PAID 지급은 회수하지 않는다.**
 * 진행 중 등록을 연 사람만 떠나면 청구는 그대로 두고 그 등록만 닫는다(시작 전이면 여기서 CANCELED, 발급 중이면 결과 반영이 등록자가
 * 아직 ADMIN 인지 보고 아니면 그 카드를 쓰지 않는다 — [ApplyIssueResultHandler]).
 *
 * **동기 리스너다** — 멤버십을 바꾼 TX 와 워크스페이스 잠금 안에서 돈다. 그래서 잠금 순서가 명령과 같다(workspace → root → setup).
 * 진행 중이던 승인 결과는 바뀐 세대를 보고 승인 사실만 남긴다([ApplyChargeResultHandler]). 순서는 root 잠금이 선형화한다.
 * workspace 는 billing 을 모른다 — 워크스페이스가 내는 이벤트를 billing 이 받는다.
 *
 * 유료 기간(ACTIVE)에 **결제자**가 떠나 멈췄으면 남은 ADMIN 마다 앱 안 알림 하나를 같은 TX 에서 남긴다(APP-1588) — 그대로 두면 기간 끝에
 * 조용히 Free 가 된다. 공간 삭제·FREE/ENDED 구독은 알리지 않는다.
 */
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
        // 공개 callback 이 setup 행만 잠그고 바꾸므로 잠근 인스턴스로 본다
        val setup = setups.findInProgressBySubscriptionId(subscriptionId)?.id?.let(setups::findByIdForUpdate)
        val payerLeft = methods.findActiveBySubscriptionId(subscriptionId)?.payerUserId == userId
        // 삭제는 멤버마다 이벤트가 온다. 첫 번째에서 한 번만 멈춘다. 청구는 결제자가 떠날 때만 멈춘다
        val halt = if (deleted) root.acceptNewGrants else payerLeft
        if (!halt) {
            // 등록을 연 사람만 떠났으면 그 등록만 닫는다. 이미 발급 중인 등록은 결과 반영이 등록자의 ADMIN 여부를 다시 본다([ApplyIssueResultHandler])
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
        // 결제자가 떠났거나 공간이 지워졌으면 그 카드로 다시 청구하지 않는다 — 빌링키를 지운다(미정산 거래가 끝난 뒤 worker 가 보낸다)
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

    /**
     * 그 시점의 ADMIN 마다 하나(떠났거나 내려온 본인 제외). 알림 디스패처가 동기 리스너라 멤버십 변경 TX 안에서 행이 생긴다. 중복 방지 키는
     * 올린 뒤의 청구 세대다 — 같은 중단은 수신자마다 한 번이고, 재개한 뒤 다시 멈추면 세대가 달라 새 알림이다.
     */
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

        /** 알림 정책 표(`NotificationKind`)의 이름. billing 은 알림 도메인을 import 하지 않는다. */
        private const val BILLING_STOPPED_NOTIFICATION = "SUBSCRIPTION_BILLING_STOPPED"
    }
}
