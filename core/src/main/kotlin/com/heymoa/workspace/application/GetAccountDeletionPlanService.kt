package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.AccountDeletionPlanItem
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 탈퇴 화면의 워크스페이스별 처리 목록(PRO-69, APP-1381). 지금 상태로 계산한다. */
@Service
class GetAccountDeletionPlanService(private val plan: AccountDeletionPlanHandler) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String): List<AccountDeletionPlanItem> = plan.plan(userId)
}
