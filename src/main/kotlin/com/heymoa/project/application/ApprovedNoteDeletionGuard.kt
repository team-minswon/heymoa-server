package com.heymoa.project.application

import com.heymoa.note.application.NoteDeletionGuard
import com.heymoa.note.application.exception.NoteApprovedException
import org.springframework.stereotype.Component

@Component
class ApprovedNoteDeletionGuard(private val approvals: MeetingApprovalRepository) : NoteDeletionGuard {
    override fun check(noteId: String) {
        if (approvals.existsByNoteId(noteId)) throw NoteApprovedException()
    }
}
