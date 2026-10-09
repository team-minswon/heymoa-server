package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteListPage
import java.time.Instant

/**
 * `limit` 이 없으면 커서 뒤(커서도 없으면 처음부터)의 전건이다. [hasMore] 가 true 일 때만 [nextSortedAt]·[nextNoteId] 에 값이 있고, 다음 요청이 `afterSortedAt`·`afterNoteId` 로
 * 그대로 실어 보낸다. 요청에 `limit` 이 없으면 전건이라 [hasMore] 는 늘 false 다.
 */
data class NoteListResponse(
    val notes: List<NoteListItemResponse>,
    val hasMore: Boolean,
    val nextSortedAt: Instant?,
    val nextNoteId: String?,
) {
    companion object {
        fun from(page: NoteListPage): NoteListResponse = NoteListResponse(
            page.notes.map(NoteListItemResponse::from),
            page.hasMore,
            page.nextCursor?.sortedAt,
            page.nextCursor?.noteId,
        )
    }
}
