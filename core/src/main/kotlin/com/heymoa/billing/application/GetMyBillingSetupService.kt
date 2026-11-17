package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingSetupStatusResult
import com.heymoa.billing.application.exception.BillingSetupNotFoundException
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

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
