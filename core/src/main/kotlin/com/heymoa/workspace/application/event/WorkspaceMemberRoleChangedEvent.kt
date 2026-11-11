package com.heymoa.workspace.application.event

import com.heymoa.workspace.domain.WorkspaceMemberRole

/**
 * 멤버의 역할이 바뀌었다. 역할 변경 TX 안(워크스페이스 잠금 아래)에서 동기로 발행한다 — 구독자가 같은 TX 에서 반응해야 강등과 그 반응이
 * 함께 커밋되거나 함께 롤백된다. 결제가 강등된 담당자의 자동 갱신을 멈춘다(PRO-75).
 */
data class WorkspaceMemberRoleChangedEvent(
    val workspaceId: String,
    val userId: String,
    val previousRole: WorkspaceMemberRole,
    val role: WorkspaceMemberRole,
)
