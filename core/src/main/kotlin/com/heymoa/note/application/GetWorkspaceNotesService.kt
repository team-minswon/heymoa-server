package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteListCursor
import com.heymoa.note.application.dto.NoteListPage
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class GetWorkspaceNotesService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val noteQueryDao: NoteQueryDao,
) {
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
