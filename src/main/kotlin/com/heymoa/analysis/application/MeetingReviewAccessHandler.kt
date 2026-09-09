package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingNotEndedException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.MeetingStatus
import org.springframework.stereotype.Component

@Component
class MeetingReviewAccessHandler(
    private val access: NoteAccessHandler,
    private val notes: NoteRepository,
    private val reviews: MeetingReviewRepository,
) {
    fun lockNote(userId: String, noteId: String) {
        access.requireNoteMember(userId, noteId)
        val note = notes.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
        if (note.meetingStartedById != userId) throw NotMeetingStarterException()
        if (note.meetingStatus != MeetingStatus.ENDED) throw MeetingNotEndedException()
    }

    fun lockReview(userId: String, noteId: String): MeetingReview {
        lockNote(userId, noteId)
        return reviews.findByNoteIdForUpdate(noteId) ?: throw MeetingReviewNotFoundException()
    }
}
