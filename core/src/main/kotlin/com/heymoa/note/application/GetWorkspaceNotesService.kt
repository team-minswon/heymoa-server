package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteListCursor
import com.heymoa.note.application.dto.NoteListPage
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * 워크스페이스의 회의 목록.
 *
 * **`/internal/v1/workspaces/{id}/notes` 를 재사용하지 않는다.** 그쪽은 heymoa-ai 전용이고
 * **인증 주체가 아예 없다** — `workspaceId` 만 받아 그 워크스페이스의 노트를 전부 돌려준다.
 * 브라우저에 열면 워크스페이스 id 만으로 남의 회의 목록이 나온다. 겹치는 것은 조인 한 줄이고
 * 투영도 다르다.
 */
@Service
class GetWorkspaceNotesService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val noteQueryDao: NoteQueryDao,
) {
    /** [limit] 이 없으면 커서 뒤(커서도 없으면 처음부터)의 전건이다. */
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        limit: Int? = null,
        afterSortedAt: Instant? = null,
        afterNoteId: String? = null,
        meetingStatus: MeetingStatus? = null,
    ): NoteListPage {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        // 커서는 둘을 함께 받는다. 유효한 값 중 하나만 오면 처음부터다(범위 밖 시각은 컨트롤러가 먼저 400 으로 거절한다).
        val after = if (afterSortedAt != null &&
            afterNoteId != null
        ) {
            NoteListCursor(afterSortedAt, afterNoteId)
        } else {
            null
        }
        return noteQueryDao.findPageByWorkspaceId(workspaceId, limit, after, meetingStatus)
    }
}
