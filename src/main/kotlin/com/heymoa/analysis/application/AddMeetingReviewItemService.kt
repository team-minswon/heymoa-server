package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AddMeetingReviewItemCommand
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.proposal.domain.ProposalKind
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

/** 사람이 읽은 검토 판으로 항목을 더합니다. 검사와 저장은 에이전트의 추가와 같은 [AddMeetingReviewItemHandler] 를 지납니다. */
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
