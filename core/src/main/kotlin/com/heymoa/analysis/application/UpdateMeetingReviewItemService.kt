package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.DecisionChange
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewRejectReason
import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.analysis.domain.ReviewDecision
import com.heymoa.shared.application.MeetingReviewLifecycle
import com.heymoa.shared.application.reject
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateMeetingReviewItemService(
    private val access: MeetingReviewAccessHandler,
    private val assignees: AssigneeHandler,
    private val suggestions: MeetingReviewSuggestionHandler,
    private val lifecycle: MeetingReviewLifecycle,
    private val reviews: MeetingReviewRepository,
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
        requireDecisionsAllowed(noteId, item, command.decisions)
        val changed = item.copy(
            content = command.content ?: item.content,
            included = command.included ?: item.included,
            assignee = if (command.assignee != null) assignee else item.assignee,
            due = if (command.due != null) command.due.value else item.due,
            decisions = decided(item.decisions, command.decisions),
        )
        // 선택만 바뀐 것은 사람이 항목을 고친 것이 아니라 edited 를 올리지 않는다
        val edited = item.edited || changed.copy(decisions = item.decisions) != item
        val before = review.revision
        review.replace(command.expectedReviewVersion, command.expectedItemRevision, changed.copy(edited = edited))
        val snapshot = MeetingReviewSnapshot.of(reviews.save(review))
        if (snapshot.revision != before) lifecycle.saved(noteId, snapshot.id, snapshot.revision)
        return snapshot
    }

    /** 선택은 그 항목의 현재 제안에만 둡니다. 대체는 끝내기·유지, 기존 할 일 변경은 반영·유지만 받습니다. */
    private fun requireDecisionsAllowed(noteId: String, item: MeetingReviewItem, changes: List<DecisionChange>) {
        if (changes.isEmpty()) return
        val suggested = suggestions.suggestions(noteId, listOf(item))[item.itemId]
        val replacements = suggested?.replacements.orEmpty().map { it.target.itemId }.toSet()
        val taskChanges = suggested?.taskChanges.orEmpty().map { it.target.itemId }.toSet()
        reject(
            MeetingReviewRejectReason.DECISION_TARGET_UNKNOWN to
                changes.any { it.targetId !in replacements && it.targetId !in taskChanges },
            MeetingReviewRejectReason.DECISION_NOT_ALLOWED to changes.any {
                (it.targetId in replacements && it.decision == MeetingSuggestionDecision.APPLIED) ||
                    (it.targetId in taskChanges && it.decision == MeetingSuggestionDecision.END)
            },
        ) { MeetingReviewInvalidException(it) }
    }

    private fun decided(current: List<ReviewDecision>, changes: List<DecisionChange>): List<ReviewDecision> {
        val byTarget = current.associate { it.targetId to it.decision }.toMutableMap()
        changes.forEach { change ->
            val decision = change.decision
            if (decision == null) byTarget.remove(change.targetId) else byTarget[change.targetId] = decision
        }
        return byTarget.map { (targetId, decision) -> ReviewDecision(targetId, decision) }.sortedBy { it.targetId }
    }
}
