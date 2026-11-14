package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingSetupStatusResult
import com.heymoa.billing.application.exception.BillingSetupNotFoundException
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 원 등록자 전용 등록 상태. 남의 등록은 404 다. 그 공간의 ADMIN 이 아니게 됐으면(나가기·강등·삭제) `ACCESS_LOST` 와 상태만 준다 —
 * 다른 공간으로 넘어가 보여 주지 않는다. 조회는 실행을 트리거하지 않는다.
 */
@Service
class GetMyBillingSetupService(
    private val setups: SetupRepository,
    private val subscriptions: SubscriptionRepository,
    private val members: WorkspaceMemberRepository,
    private val view: BillingSetupViewHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, setupId: String): BillingSetupStatusResult {
        val setup =
            setups.findById(setupId)?.takeIf { it.actorUserId == userId } ?: throw BillingSetupNotFoundException()
        val workspaceId = requireNotNull(subscriptions.findById(setup.subscriptionId)).workspaceId
        val accessLost = members.findByWorkspaceIdAndUserId(workspaceId, userId)?.role != WorkspaceMemberRole.ADMIN
        return view.statusOf(setup, workspaceId, accessLost)
    }
}
