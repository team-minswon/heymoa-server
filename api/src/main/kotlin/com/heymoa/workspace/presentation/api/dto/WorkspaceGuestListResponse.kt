package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.WorkspaceGuestListPage

/** [totalCount] 는 쪽과 무관한 전체 수입니다. [hasMore] 가 true 일 때만 다음 커서가 있고, `limit` 이 없으면 [hasMore] 는 늘 false 입니다. */
data class WorkspaceGuestListResponse(
    val guests: List<WorkspaceGuestResponse>,
    val totalCount: Long,
    val hasMore: Boolean,
    val nextDisplayName: String?,
    val nextGuestId: String?,
) {
    companion object {
        fun from(page: WorkspaceGuestListPage): WorkspaceGuestListResponse = WorkspaceGuestListResponse(
            page.guests.map(WorkspaceGuestResponse::from),
            page.totalCount,
            page.hasMore,
            page.nextCursor?.displayName,
            page.nextCursor?.guestId,
        )
    }
}
