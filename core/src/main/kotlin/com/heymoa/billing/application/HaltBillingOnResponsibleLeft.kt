package com.heymoa.billing.application

import com.heymoa.workspace.application.event.WorkspaceMemberRoleChangedEvent
import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 구독 담당자(ACTIVE 수단의 결제자 또는 진행 중 등록의 등록자)가 나가거나·추방되거나·탈퇴하거나·ADMIN 에서 강등되면 그 공간의 청구를
 * 멈춘다 — 청구 세대를 올리고 자동 갱신을 끄고 시작 전 등록을 닫는다. 공간 삭제면 담당자와 무관하게 새 권한 반영도 막는다.
 * **이미 커밋된 PAID 지급은 회수하지 않는다.**
 *
 * **동기 리스너다** — 멤버십을 바꾼 TX 와 워크스페이스 잠금 안에서 돈다. 그래서 잠금 순서가 명령과 같다(workspace → root → setup).
 * 진행 중이던 승인 결과는 바뀐 세대를 보고 승인 사실만 남긴다([ApplyChargeResultHandler]). 순서는 root 잠금이 선형화한다.
 * workspace 는 billing 을 모른다 — 워크스페이스가 내는 이벤트를 billing 이 받는다.
 */
@Component
class HaltBillingOnResponsibleLeft(
    private val subscriptions: SubscriptionRepository,
    private val methods: PaymentMethodRepository,
    private val setups: SetupRepository,
    private val keyDeletion: BillingKeyDeletionHandler,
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
        val responsible = payerLeft || setup?.actorUserId == userId
        // 삭제는 멤버마다 이벤트가 온다. 첫 번째에서 한 번만 멈춘다
        val halt = if (deleted) root.acceptNewGrants else responsible
        if (!halt) return
        subscriptions.save(root.apply { haltCharges(denyNewGrants = deleted) })
        // 결제자가 떠났거나 공간이 지워졌으면 그 카드로 다시 청구하지 않는다 — 빌링키를 지운다(미정산 거래가 끝난 뒤 worker 가 보낸다)
        if (payerLeft || deleted) keyDeletion.request(subscriptionId, reason, clock.instant())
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

    companion object {
        const val RESPONSIBLE_LEFT = "RESPONSIBLE_LEFT"
    }
}
