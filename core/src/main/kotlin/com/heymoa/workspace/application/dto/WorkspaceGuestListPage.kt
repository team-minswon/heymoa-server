package com.heymoa.workspace.application.dto

data class WorkspaceGuestCursor(val displayName: String, val guestId: String)

/** [totalCount] 는 커서와 무관한 워크스페이스의 임시 참여자 전체 수입니다. 쪽 크기를 안 정하면 전건이라 [hasMore] 는 늘 false 입니다. */
data class WorkspaceGuestListPage(
    val guests: List<WorkspaceGuestProjection>,
    val totalCount: Long,
    val hasMore: Boolean,
    val nextCursor: WorkspaceGuestCursor?,
)
