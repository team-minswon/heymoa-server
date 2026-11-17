package com.heymoa.auth.presentation.api.dto

import com.heymoa.user.domain.AccountDeletionReasonCode
import com.heymoa.workspace.application.dto.AccountDeletionAction
import com.heymoa.workspace.application.dto.AccountDeletionPlanItem
import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.application.dto.WorkspaceWithdrawalDecision
import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size

data class AccountDeletionPlanResponse(val workspaces: List<AccountDeletionPlanWorkspaceResponse>)

data class AccountDeletionPlanWorkspaceResponse(
    val workspaceId: String,
    val name: String,
    val action: AccountDeletionAction,
    val successorCandidates: List<AccountDeletionPlanMemberResponse>,
    val defaultSuccessorUserId: String?,
) {
    companion object {
        fun from(item: AccountDeletionPlanItem) = AccountDeletionPlanWorkspaceResponse(
            workspaceId = item.workspaceId,
            name = item.name,
            action = item.action,
            successorCandidates = item.successorCandidates.map(AccountDeletionPlanMemberResponse::from),
            defaultSuccessorUserId = item.defaultSuccessorUserId,
        )
    }
}

data class AccountDeletionPlanMemberResponse(val userId: String, val name: String, val email: String) {
    companion object {
        fun from(member: WorkspaceMemberProjection) =
            AccountDeletionPlanMemberResponse(member.userId, member.name, member.email)
    }
}

data class DeleteAccountRequest(
    @field:NotNull @field:Size(max = 50) val confirmation: String?,
    val workspaces: List<@Valid WorkspaceDecisionRequest> = emptyList(),
    @field:Valid val reason: WithdrawalReasonRequest? = null,
) {
    override fun toString() = "DeleteAccountRequest(workspaces=$workspaces, reason=${reason?.code})"
}

data class WorkspaceDecisionRequest(
    @field:NotNull @field:Size(min = 13, max = 13) val workspaceId: String?,
    @field:NotNull val decision: WorkspaceWithdrawalDecision?,
    @field:Size(min = 13, max = 13) val successorUserId: String? = null,
)

data class WithdrawalReasonRequest(
    @field:NotNull val code: AccountDeletionReasonCode?,
    @field:Size(max = AccountDeletionReasonCode.MAX_DETAIL_LENGTH) val detail: String? = null,
) {
    override fun toString() = "WithdrawalReasonRequest(code=$code)"
}
