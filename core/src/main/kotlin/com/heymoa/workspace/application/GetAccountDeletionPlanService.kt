package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.AccountDeletionPlanItem
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAccountDeletionPlanService(private val plan: AccountDeletionPlanHandler) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String): List<AccountDeletionPlanItem> = plan.plan(userId)
}
