package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.dto.PatchMeetingReviewItemCommand
import com.heymoa.shared.application.Patched
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class BatchPatchMeetingReviewItemsService(
    private val access: MeetingReviewAccessHandler,
    private val items: PatchMeetingReviewItemHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        commands: List<PatchMeetingReviewItemCommand>,
    ): List<Patched<MeetingReviewSnapshot>> {
        val review = access.lockReview(userId, noteId)
        val patched = commands.map { items.patch(review, it) }
        log.info("검토 항목 일괄 수정 완료: userId={}, noteId={}, count={}", userId, noteId, commands.size)
        return patched
    }
}
