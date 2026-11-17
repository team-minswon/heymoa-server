package com.heymoa.workspace.application.dto

enum class AccountDeletionAction {
    DELETE,

    LEAVE,

    TRANSFER_OR_DELETE,
}

enum class WorkspaceWithdrawalDecision {
    TRANSFER,
    DELETE,
}

data class AccountDeletionPlanItem(
    val workspaceId: String,
    val name: String,
    val action: AccountDeletionAction,
    val successorCandidates: List<WorkspaceMemberProjection>,
) {
    val defaultSuccessorUserId: String? get() = successorCandidates.firstOrNull()?.userId
}
