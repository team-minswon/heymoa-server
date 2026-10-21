package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteListCursor
import com.heymoa.note.application.dto.NoteListPage
import com.heymoa.note.domain.MeetingStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class GetNotesService(private val noteAccessHandler: NoteAccessHandler, private val noteQueryDao: NoteQueryDao) {
    /** [limit] 이 없으면 커서 뒤(커서도 없으면 처음부터)의 전건이다. */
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
        // 커서는 둘을 함께 받는다. 유효한 값 중 하나만 오면 처음부터다(범위 밖 시각은 컨트롤러가 먼저 400 으로 거절한다).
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
