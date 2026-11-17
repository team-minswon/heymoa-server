package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateMeetingReviewItemService(
    private val access: MeetingReviewAccessHandler,
    private val items: PatchMeetingReviewItemHandler,
) {
    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        itemId: String,
        command: UpdateMeetingReviewItemCommand,
    ): MeetingReviewSnapshot = items.revise(userId, noteId, access.lockReview(userId, noteId), itemId, command)
}
