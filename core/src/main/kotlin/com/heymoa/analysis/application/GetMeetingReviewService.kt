package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetMeetingReviewService(private val access: NoteAccessHandler, private val reviews: MeetingReviewRepository) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): MeetingReviewSnapshot {
        access.requireNoteMember(userId, noteId)
        return MeetingReviewSnapshot.of(reviews.findByNoteId(noteId) ?: throw MeetingReviewNotFoundException())
    }
}
