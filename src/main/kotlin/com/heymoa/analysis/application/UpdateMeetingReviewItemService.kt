package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewRejectReason
import com.heymoa.analysis.infra.MeetingReviewLifecycleLog
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateMeetingReviewItemService(
    private val access: MeetingReviewAccessHandler,
    private val assignees: AssigneeHandler,
    private val lifecycle: MeetingReviewLifecycleLog,
) {
    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        itemId: String,
        command: UpdateMeetingReviewItemCommand,
    ): MeetingReviewSnapshot {
        val review = access.lockReview(userId, noteId)
        val item = review.items.singleOrNull { it.itemId == itemId } ?: throw MeetingReviewNotFoundException()
        val assignee = command.assignee?.value
        if (!MeetingReviewItem.acceptsAssignee(item.kind) && (assignee != null || command.due?.value != null)) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.ASSIGNEE_NOT_ALLOWED)
        }
        if (assignee != null && !assignees.assignableOnNote(userId, noteId, assignee)) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.ASSIGNEE_UNKNOWN)
        }
        val changed = item.copy(
            content = command.content ?: item.content,
            included = command.included ?: item.included,
            assignee = if (command.assignee != null) assignee else item.assignee,
            due = if (command.due != null) command.due.value else item.due,
        )
        val before = review.revision
        review.replace(
            command.expectedReviewVersion,
            command.expectedItemRevision,
            if (item == changed) item else changed.copy(edited = true),
        )
        val snapshot = MeetingReviewSnapshot.of(review)
        if (snapshot.revision != before) lifecycle.saved(noteId, snapshot.id, snapshot.revision)
        return snapshot
    }
}
