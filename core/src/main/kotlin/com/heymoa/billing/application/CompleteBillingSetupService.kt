package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingSetupStatusResult
import com.heymoa.billing.application.dto.CompleteBillingSetupCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingSetupNotFoundException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.Subscription
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 원 등록자이며 지금 ADMIN 인 사람이 인증을 마친 등록의 발급을 맡긴다. **업무 키는 setupId 자체** — 몇 번을 불러도, 새 requestKey 로도
 * 첫 승인은 하나다. AUTHORIZED → ISSUING(바로 실행 예정)이고 구매면 root 잠금 아래 같은 조건의 OPEN cycle 을 재사용하거나 만들어 잇는다.
 * 이미 시작·완료된 등록은 현재 상태를 그대로 돌려준다. **PG 를 부르지 않는다** — 실행은 tick 이 한다.
 *
 * 잠금: workspace → root → setup → cycle.
 */
@Service
class CompleteBillingSetupService(
    private val commandHandler: BillingCommandHandler,
    private val subscriptions: SubscriptionRepository,
    private val setups: SetupRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val view: BillingSetupViewHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CompleteBillingSetupCommand): BillingSetupStatusResult {
        commandHandler.lockAsAdmin(command.workspaceId, command.userId)
        val root = commandHandler.lockRoot(command.workspaceId) ?: throw BillingSetupNotFoundException()
        val setup = setups.findByIdForUpdate(command.setupId)
            ?.takeIf { it.subscriptionId == root.id && it.actorUserId == command.userId }
            ?: throw BillingSetupNotFoundException()
        val now = clock.instant()
        if (setup.status == SetupStatus.AUTHORIZED && setup.expiresAt <= now) {
            setups.save(setup.apply { expire() })
        } else if (setup.status == SetupStatus.AUTHORIZED) {
            if (attempts.existsUnsettledBySubscriptionId(setup.subscriptionId)) throw BillingInProgressException()
            val cycleId = if (setup.purpose == SetupPurpose.PURCHASE) purchaseCycleId(root, setup) else null
            setups.save(setup.apply { requestIssue(cycleId, now) })
            log.info(
                "결제 카드 발급 요청 접수 완료: workspaceId={}, userId={}, setupId={}, cycleId={}",
                command.workspaceId,
                command.userId,
                command.setupId,
                cycleId,
            )
        }
        return view.statusOf(setup, command.workspaceId, accessLost = false)
    }

    /**
     * 같은 계약·같은 상품·동의 조건의 OPEN cycle 은 재사용한다. 계약이나 조건이 다르면 그 금액을 이 동의로 청구하지 않는다 — 확정 실패만 있고
     * 미정산·수동 확인·승인이 없을 때만 ABANDONED 로 닫고 새 cycle 을 연다(설계 19). 그 밖은 상태가 바뀐 것으로 거절한다.
     */
    private fun purchaseCycleId(root: Subscription, setup: Setup): String? {
        val open = cycles.findOpenBySubscriptionIdForUpdate(setup.subscriptionId)
        if (open != null) {
            // 계약이 바뀌었으면(새 구매에서 새 계약이 붙음, D04 8번) 조건이 바뀐 것과 같이 다룬다
            if (open.contractId == setup.contractId && open.planSnapshot == setup.plan) return open.id
            val tried = attempts.findAllByCycleId(requireNotNull(open.id))
            if (tried.any { it.status != AttemptStatus.FAILED || it.requiresManualReview }) {
                throw BillingStateChangedException()
            }
            cycles.save(open.apply { abandon() })
            log.info("결제 cycle 조건 변경으로 종료 완료: cycleId={}, setupId={}", open.id, setup.id)
        }
        val created = cycles.save(
            Cycle.purchase(setup.subscriptionId, setup.contractId, root.allocateCycleNumber(), setup.plan),
        )
        subscriptions.save(root)
        return created.id
    }
}
