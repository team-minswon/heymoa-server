package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 사람이 검토 항목을 고칩니다. 검사와 저장은 에이전트의 바꾼 필드만 덮어쓰기와 같은 [PatchMeetingReviewItemHandler] 를 지납니다. */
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
