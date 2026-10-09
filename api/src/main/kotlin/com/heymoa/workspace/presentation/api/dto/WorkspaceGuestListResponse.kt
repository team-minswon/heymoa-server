package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.WorkspaceGuestListPage

/**
 * [totalCount] 는 쪽·커서와 무관한 임시 참여자 전체 수다.
 * `limit` 이 없으면 커서 뒤(커서도 없으면 처음부터)의 전건이다. [hasMore] 가 true 일 때만 [nextDisplayName]·[nextGuestId] 에
 * 값이 있고, 다음 요청이 `afterDisplayName`·`afterGuestId` 로 그대로 실어 보낸다. 요청에 `limit` 이 없으면 [hasMore] 는 늘 false 다.
 */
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
