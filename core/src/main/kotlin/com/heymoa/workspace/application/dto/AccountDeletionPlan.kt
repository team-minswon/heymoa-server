package com.heymoa.workspace.application.dto

/** 탈퇴할 때 워크스페이스마다 하는 일(PRO-69, APP-1381). 서버가 지금 상태로 계산하고 탈퇴 요청 때 같은 규칙으로 다시 계산한다. */
enum class AccountDeletionAction {
    /** 나 혼자 쓰는 워크스페이스 — 지운다 */
    DELETE,

    /** 다른 관리자가 있거나 내가 멤버 — 나간다 */
    LEAVE,

    /** 내가 유일한 관리자이고 다른 멤버가 있다 — 관리자를 넘기거나 지운다(고른다) */
    TRANSFER_OR_DELETE,
}

/** [TRANSFER_OR_DELETE] 워크스페이스에서 사용자가 고른 것. */
enum class WorkspaceWithdrawalDecision {
    TRANSFER,
    DELETE,
}

data class AccountDeletionPlanItem(
    val workspaceId: String,
    val name: String,
    val action: AccountDeletionAction,
    /** [AccountDeletionAction.TRANSFER_OR_DELETE] 일 때 넘겨받을 수 있는 멤버, 가입순 */
    val successorCandidates: List<WorkspaceMemberProjection>,
) {
    /** 기본으로 고를 사람 — 가장 오래된 멤버. 넘기기 대상이 아니면 null */
    val defaultSuccessorUserId: String? get() = successorCandidates.firstOrNull()?.userId
}
