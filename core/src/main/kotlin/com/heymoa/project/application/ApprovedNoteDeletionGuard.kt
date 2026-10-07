package com.heymoa.project.application

import com.heymoa.note.application.NoteDeletionGuard
import com.heymoa.note.application.exception.NoteApprovedException
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component

/** 승인된 회의는 검토본도 있다. 더 구체적인 이 코드가 [com.heymoa.analysis.application.AnalyzedNoteDeletionGuard] 보다 먼저 나간다. */
@Order(1)
@Component
class ApprovedNoteDeletionGuard(private val approvals: MeetingApprovalRepository) : NoteDeletionGuard {
    override fun check(noteId: String) {
        if (approvals.existsByNoteId(noteId)) throw NoteApprovedException()
    }
}
