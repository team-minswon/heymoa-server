package com.heymoa.workspace.application.dto

/** 임시 참여자 목록의 이어 읽기 위치. 정렬 축 `(displayName, guestId)` 오름차순에서 **이보다 뒤**부터 읽는다. */
data class WorkspaceGuestCursor(val displayName: String, val guestId: String)

/**
 * 임시 참여자 목록 한 쪽. [hasMore] 는 한 건 더 읽어서 정한다 — 총 개수를 세면 매 요청이 전건을 훑는다.
 * 쪽 크기를 안 정하면 커서 뒤(커서도 없으면 처음부터)의 전건이라 [hasMore] 는 늘 false 다.
 *
 * [totalCount] 는 **커서와 무관한 워크스페이스의 임시 참여자 전체 수**다 — 화면이 「N명」을 쪽 수와 상관없이 말해야 한다.
 */
data class WorkspaceGuestListPage(
    val guests: List<WorkspaceGuestProjection>,
    val totalCount: Long,
    val hasMore: Boolean,
    val nextCursor: WorkspaceGuestCursor?,
)
