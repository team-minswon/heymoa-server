package com.heymoa.auth.presentation.api.dto

import com.heymoa.user.domain.AccountDeletionReasonCode
import com.heymoa.workspace.application.dto.AccountDeletionAction
import com.heymoa.workspace.application.dto.AccountDeletionPlanItem
import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.application.dto.WorkspaceWithdrawalDecision
import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size

/** 탈퇴 화면의 워크스페이스별 처리 목록(PRO-69, APP-1381). */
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

/**
 * 탈퇴 요청(PRO-69, APP-1381). [confirmation] 은 「회원 탈퇴」와 앞뒤 공백만 걷고 정확히 같아야 한다. [workspaces] 는 처리 목록에서
 * `TRANSFER_OR_DELETE` 인 워크스페이스마다 하나다. 재로그인 증명은 HttpOnly 쿠키 `reauth_proof` 로 온다.
 */
data class DeleteAccountRequest(
    @field:NotNull @field:Size(max = 50) val confirmation: String?,
    val workspaces: List<@Valid WorkspaceDecisionRequest> = emptyList(),
    @field:Valid val reason: WithdrawalReasonRequest? = null,
) {
    /** 자유 입력이 로그로 새지 않게 문자열 표현에서 뺀다. */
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
