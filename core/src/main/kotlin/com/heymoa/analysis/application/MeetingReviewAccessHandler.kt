package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingNotEndedException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteRepository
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
        // 검토본은 멤버 누구나 만진다. 시작자 전용이던 동안, 시작한 사람이 퇴사하면 그 회의록은
        // 영영 잠겼다 — 같은 회의록의 화자 지정은 이미 「멤버면 누구나」였다.
        if (note.meetingStatus != MeetingStatus.ENDED) throw MeetingNotEndedException()
    }

    fun lockReview(userId: String, noteId: String): MeetingReview {
        lockNote(userId, noteId)
        return reviews.findByNoteIdForUpdate(noteId) ?: throw MeetingReviewNotFoundException()
    }
}
