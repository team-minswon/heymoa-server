package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.shared.application.MeetingReviewLifecycle
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * ITEM_ENRICHMENT 결과의 담당·기한을 검토 항목에 반영합니다. 사람이 손댄(`edited`) 항목은 덮지 않고, 확정된 검토본은 바꾸지
 * 않습니다. 결과에 값이 없는 필드는 지금 값을 그대로 둡니다.
 *
 * 검토본을 처음 읽는 것이 잠금 조회여야 합니다. 비잠금으로 먼저 읽으면 그 사이 커밋된 사람의 편집이 영속성 컨텍스트에 낡은 채로 남아
 * `edited` 판정이 틀립니다. 없으면 만든 뒤 반영합니다(요청 A 보다 요청 B 가 먼저 와도 같습니다).
 */
@Component
class ApplyItemEnrichmentToReviewHandler(
    private val reviews: MeetingReviewRepository,
    private val create: CreateMeetingReviewHandler,
    private val lifecycle: MeetingReviewLifecycle,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    operator fun invoke(
        noteId: String,
        assignments: List<MeetingRelationsResult.Assignment>,
        enrichment: MeetingItemEnrichmentResult,
    ) {
        val review = reviews.findByNoteIdForUpdate(noteId)
            ?: run {
                create.ensure(noteId, assignments)
                reviews.findByNoteIdForUpdate(noteId)
            }
            ?: return
        val reviewId = requireNotNull(review.id)
        if (review.approvalId != null) {
            lifecycle.enrichmentSkipped(noteId, reviewId, "CONFIRMED")
            return
        }
        val byProposal = enrichment.assignments.associateBy { it.proposal.proposalId }
        var changed = 0
        review.items.forEach { item ->
            if (item.edited || !MeetingReviewItem.acceptsAssignee(item.kind)) return@forEach
            val found = item.originalProposalRef?.proposalId?.let(byProposal::get) ?: return@forEach
            val assignee = found.assignee?.toAssignee(noteId) ?: item.assignee
            val due = found.due ?: item.due
            if (assignee == item.assignee && due == item.due) return@forEach
            review.replace(review.revision, item.revision, item.copy(assignee = assignee, due = due))
            changed++
        }
        if (changed == 0) return
        // 모델은 변경 감지로 저장되지 않으므로 바꾼 뒤 명시 저장합니다. 호출자가 곧 `changed(noteId)` 를 부르니 그 앞입니다.
        reviews.save(review)
        lifecycle.enriched(noteId, reviewId, changed, review.revision)
    }
}
