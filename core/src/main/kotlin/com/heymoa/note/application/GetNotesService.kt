package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteListCursor
import com.heymoa.note.application.dto.NoteListPage
import com.heymoa.note.domain.MeetingStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class GetNotesService(private val noteAccessHandler: NoteAccessHandler, private val noteQueryDao: NoteQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        projectId: String,
        limit: Int? = null,
        afterSortedAt: Instant? = null,
        afterNoteId: String? = null,
        meetingStatus: MeetingStatus? = null,
    ): NoteListPage {
        noteAccessHandler.requireProjectMember(userId, projectId)
        val after = if (afterSortedAt != null &&
            afterNoteId != null
        ) {
            NoteListCursor(afterSortedAt, afterNoteId)
        } else {
            null
        }
        return noteQueryDao.findPageByProjectId(projectId, limit, after, meetingStatus)
    }
}
