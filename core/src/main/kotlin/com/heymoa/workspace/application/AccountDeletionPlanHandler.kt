package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.AccountDeletionAction
import com.heymoa.workspace.application.dto.AccountDeletionPlanItem
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Component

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
