package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateMeetingReviewItemService(private val access: MeetingReviewAccessHandler) {
    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        itemId: String,
        command: UpdateMeetingReviewItemCommand,
    ): MeetingReviewSnapshot {
        val review = access.lockReview(userId, noteId)
        val item = review.items.singleOrNull { it.itemId == itemId } ?: throw MeetingReviewNotFoundException()
        if (command.content?.isBlank() == true) throw MeetingReviewInvalidException()
        val changed = item.copy(
            content = command.content ?: item.content,
            included = command.included ?: item.included,
            assigneeText = if (command.assignee != null) command.assignee.value else item.assigneeText,
            dueText = if (command.due != null) command.due.value else item.dueText,
        )
        review.replace(
            command.expectedReviewVersion,
            command.expectedItemRevision,
            if (item == changed) item else changed.copy(edited = true),
        )
        return MeetingReviewSnapshot.of(review)
    }
}
