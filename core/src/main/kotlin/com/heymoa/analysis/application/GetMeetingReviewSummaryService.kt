package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSummary
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetMeetingReviewSummaryService(
    private val access: NoteAccessHandler,
    private val summaries: MeetingReviewSummaryHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): MeetingReviewSummary {
        access.requireNoteMember(userId, noteId)
        return summaries.read(noteId)
    }
}
