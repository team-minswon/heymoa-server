package com.heymoa.note.application.dto

import java.time.Instant

/** 노트 목록의 이어 읽기 위치. 정렬 축 `(sortedAt, noteId)` 내림차순에서 **이보다 뒤**(더 오래된 쪽)부터 읽는다. */
data class NoteListCursor(val sortedAt: Instant, val noteId: String)

/**
 * 노트 목록 한 쪽. [hasMore] 는 한 건 더 읽어서 정한다 — 총 개수를 세면 노트가 쌓일수록 매 요청이 전건을 훑는다.
 * 쪽 크기를 안 정하면 전건이라 [hasMore] 는 늘 false 다.
 */
data class NoteListPage(val notes: List<NoteListProjection>, val hasMore: Boolean) {
    /**
     * 다음 요청이 그대로 실어 보낼 커서. 더 없으면 null 이다. 정렬 키는 DAO 의 정렬 식과 같은
     * `meetingStartedAt ?: createdAt` 이다 — [NoteListProjection.meetingStartedAt] 이 이미 세션 fallback 을 거쳤다.
     */
    val nextCursor: NoteListCursor?
        get() = if (hasMore) {
            notes.lastOrNull()?.let {
                NoteListCursor(it.meetingStartedAt ?: it.createdAt, it.noteId)
            }
        } else {
            null
        }
}
