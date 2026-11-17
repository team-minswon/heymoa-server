package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AddMeetingReviewItemCommand
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.shared.domain.ProposalKind
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

@Service
class AddMeetingReviewItemService(
    private val access: MeetingReviewAccessHandler,
    private val items: AddMeetingReviewItemHandler,
) {
    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        expectedReviewVersion: Long,
        kind: ProposalKind,
        content: String,
        citations: List<ReviewCitation> = emptyList(),
        assignee: Assignee? = null,
        due: LocalDate? = null,
        topicOrdinal: Int? = null,
    ): MeetingReviewSnapshot {
        val review = access.lockReview(userId, noteId)
        val command = AddMeetingReviewItemCommand(userId, noteId, kind, content, citations, assignee, due, topicOrdinal)
        return items.add(review, expectedReviewVersion, command).snapshot
    }
}
