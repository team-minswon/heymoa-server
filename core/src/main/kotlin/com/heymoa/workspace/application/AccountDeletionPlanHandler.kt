package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.AccountDeletionAction
import com.heymoa.workspace.application.dto.AccountDeletionPlanItem
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Component

/**
 * 탈퇴 처리 목록 계산(PRO-69, APP-1381). 조회와 탈퇴가 같은 규칙을 쓴다 — 탈퇴는 워크스페이스 락을 잡은 뒤 다시 계산해 화면이 보낸
 * 선택과 맞대므로, 그사이 바뀐 상태(공동 관리자 동시 탈퇴, 승계 대상 이탈)는 「처리 목록이 바뀜」으로 거절된다.
 *
 * - 나 혼자 → [AccountDeletionAction.DELETE]
 * - 내가 멤버이거나 다른 관리자가 있다 → [AccountDeletionAction.LEAVE]
 * - 내가 유일한 관리자이고 다른 멤버가 있다 → [AccountDeletionAction.TRANSFER_OR_DELETE], 후보는 나머지 멤버 가입순
 */
@Component
class AccountDeletionPlanHandler(
    private val workspaces: WorkspaceQueryDao,
    private val members: WorkspaceMemberQueryDao,
) {
    fun plan(userId: String): List<AccountDeletionPlanItem> = workspaces.findAllByUserId(userId)
        .sortedBy { it.workspaceId }
        .map { workspace -> item(workspace.workspaceId, workspace.name, userId) }

    private fun item(workspaceId: String, name: String, userId: String): AccountDeletionPlanItem {
        val all = members.findAllByWorkspaceId(workspaceId).sortedWith(compareBy({ it.joinedAt }, { it.userId }))
        val me = all.single { it.userId == userId }
        val others = all.filter { it.userId != userId }
        val action = when {
            others.isEmpty() -> AccountDeletionAction.DELETE
            me.role != WorkspaceMemberRole.ADMIN -> AccountDeletionAction.LEAVE
            others.any { it.role == WorkspaceMemberRole.ADMIN } -> AccountDeletionAction.LEAVE
            else -> AccountDeletionAction.TRANSFER_OR_DELETE
        }
        val candidates = if (action == AccountDeletionAction.TRANSFER_OR_DELETE) others else emptyList()
        return AccountDeletionPlanItem(workspaceId, name, action, candidates)
    }
}
