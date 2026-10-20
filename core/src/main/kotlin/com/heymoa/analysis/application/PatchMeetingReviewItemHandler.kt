package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AssigneeChange
import com.heymoa.analysis.application.dto.DecisionChange
import com.heymoa.analysis.application.dto.DueChange
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.dto.PatchMeetingReviewItemCommand
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewRejectReason
import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.analysis.domain.ReviewDecision
import com.heymoa.shared.application.MeetingReviewLifecycle
import com.heymoa.shared.application.Patched
import com.heymoa.shared.application.reject
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 검토 항목 수정의 공유 자리입니다. 사람의 수정([UpdateMeetingReviewItemService], 기대 판)과 에이전트의 수정([invoke], 바꾼
 * 필드만·지금 판)이 같은 잠금·담당 검사·확정 거절·저장을 지납니다.
 */
@Component
class PatchMeetingReviewItemHandler(
    private val access: MeetingReviewAccessHandler,
    private val assignees: AssigneeHandler,
    private val suggestions: MeetingReviewSuggestionHandler,
    private val lifecycle: MeetingReviewLifecycle,
    private val reviews: MeetingReviewRepository,
) {
    /**
     * 검토를 잠근 채 최신 항목을 읽어 보낸 필드만 얹고, 그 시점의 검토 판·항목 판으로 저장합니다. 같은 필드를 사람도 고쳤으면
     * 에이전트 값이 이기고 그 필드 이름이 `overwritten` 에 실립니다. 확정된 검토·끝나지 않은 회의는 공개 경로와 같이 거절합니다.
     */
    @Transactional
    operator fun invoke(command: PatchMeetingReviewItemCommand): Patched<MeetingReviewSnapshot> =
        patch(access.lockReview(command.userId, command.noteId), command)

    /**
     * 잠근 검토의 항목 하나에 보낸 필드만 얹습니다. 검토 판·항목 판은 지금 [review] 의 것이라, 같은 잠금 안에서 여러 항목을
     * 차례로 바꿔도(일괄 수정) 앞 항목이 올린 판 위에 얹힙니다.
     */
    fun patch(review: MeetingReview, command: PatchMeetingReviewItemCommand): Patched<MeetingReviewSnapshot> {
        val item = find(review, command.itemId)
        val overwritten = listOfNotNull(
            command.content?.overwritten(item.content),
            command.included?.overwritten(item.included),
            command.assignee?.overwritten(assignees.shown(item.assignee)),
            command.due?.overwritten(item.due),
        )
        val update = UpdateMeetingReviewItemCommand(
            review.revision,
            item.revision,
            command.content?.value,
            command.included?.value,
            command.assignee?.let { AssigneeChange(it.value) },
            command.due?.let { DueChange(it.value) },
        )
        return Patched(revise(command.userId, command.noteId, review, command.itemId, update), overwritten)
    }

    /**
     * 잠근 검토의 항목 하나를 [command] 대로 바꾸고 저장합니다. 준 필드만 바꾸고, 기대 판이 다르면 충돌입니다.
     * 저장은 잠근 [review] 그 인스턴스를 넘기므로, 일괄 수정이 같은 인스턴스를 이어 바꿔 저장해도 사본이 둘 생기지 않습니다.
     */
    fun revise(
        userId: String,
        noteId: String,
        review: MeetingReview,
        itemId: String,
        command: UpdateMeetingReviewItemCommand,
    ): MeetingReviewSnapshot {
        val item = find(review, itemId)
        val assignee = command.assignee?.value
        if (!MeetingReviewItem.acceptsAssignee(item.kind) && (assignee != null || command.due?.value != null)) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.ASSIGNEE_NOT_ALLOWED)
        }
        if (assignee != null && !assignees.assignableOnNote(userId, noteId, assignee)) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.ASSIGNEE_UNKNOWN)
        }
        if (command.projectSelected != null &&
            (
                !MeetingReviewItem.requiresProjectSelection(item.kind) ||
                    (command.projectSelected && !(command.included ?: item.included))
                )
        ) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.PROJECT_SELECTION_NOT_ALLOWED)
        }
        requireDecisionsAllowed(userId, noteId, item, command.decisions)
        val changed = item.copy(
            content = command.content ?: item.content,
            included = command.included ?: item.included,
            projectSelected = (command.projectSelected ?: item.projectSelected) &&
                (command.included ?: item.included),
            assignee = if (command.assignee != null) assignee else item.assignee,
            due = if (command.due != null) command.due.value else item.due,
            decisions = decided(item.decisions, command.decisions),
        )
        // 선택만 바뀐 것은 사람이 항목을 고친 것이 아니라 edited 를 올리지 않는다
        val edited =
            item.edited || changed.copy(decisions = item.decisions, projectSelected = item.projectSelected) != item
        val before = review.revision
        review.replace(command.expectedReviewVersion, command.expectedItemRevision, changed.copy(edited = edited))
        val snapshot = MeetingReviewSnapshot.of(reviews.save(review))
        if (snapshot.revision != before) lifecycle.saved(noteId, snapshot.id, snapshot.revision)
        return snapshot
    }

    private fun find(review: MeetingReview, itemId: String): MeetingReviewItem =
        review.items.singleOrNull { it.itemId == itemId } ?: throw MeetingReviewNotFoundException()

    /** 선택은 그 항목의 현재 제안에만 둡니다. 대체는 끝내기·유지, 기존 할 일 변경은 반영·유지만 받습니다. */
    private fun requireDecisionsAllowed(
        userId: String,
        noteId: String,
        item: MeetingReviewItem,
        changes: List<DecisionChange>,
    ) {
        if (changes.isEmpty()) return
        val removable = item.decisions.map { it.targetId }.toSet()
        val suggested = suggestions.suggestions(noteId, listOf(item))[item.itemId]
        val replacements = suggested?.replacements.orEmpty().map { it.target.itemId }.toSet()
        val taskChanges = suggested?.taskChanges.orEmpty().associateBy { it.target.itemId }
        reject(
            MeetingReviewRejectReason.DECISION_TARGET_UNKNOWN to
                changes.any {
                    it.targetId !in replacements && it.targetId !in taskChanges &&
                        !(it.decision == null && it.targetId in removable)
                },
        ) { MeetingReviewInvalidException(it) }
        changes.forEach { change ->
            val allowed = if (change.targetId in replacements) {
                setOf(null, MeetingSuggestionDecision.END, MeetingSuggestionDecision.KEEP)
            } else {
                setOf(
                    null,
                    MeetingSuggestionDecision.APPLY,
                    MeetingSuggestionDecision.APPLIED,
                    MeetingSuggestionDecision.KEEP,
                )
            }
            val previous = item.decisions.singleOrNull { it.targetId == change.targetId }
            if (change.decision !in allowed ||
                (previous?.decision == MeetingSuggestionDecision.APPLIED && change.decision != previous.decision)
            ) {
                throw MeetingReviewInvalidException(MeetingReviewRejectReason.DECISION_NOT_ALLOWED)
            }
            val draft = change.taskChange
            if (draft == null) {
                if (change.decision == MeetingSuggestionDecision.APPLY) {
                    throw MeetingReviewInvalidException(MeetingReviewRejectReason.DECISION_NOT_ALLOWED)
                }
                return@forEach
            }
            val target = taskChanges[change.targetId]?.target
            if (change.decision !in setOf(MeetingSuggestionDecision.APPLY, MeetingSuggestionDecision.KEEP) ||
                target == null || draft.expectedRevision != target.revision
            ) {
                throw MeetingReviewInvalidException(MeetingReviewRejectReason.DECISION_NOT_ALLOWED)
            }
            val assignee = draft.assignee?.value
            if (assignee != null && !assignees.assignableOnNote(userId, noteId, assignee)) {
                throw MeetingReviewInvalidException(MeetingReviewRejectReason.ASSIGNEE_UNKNOWN)
            }
        }
    }

    private fun decided(current: List<ReviewDecision>, changes: List<DecisionChange>): List<ReviewDecision> {
        val byTarget = current.associateBy { it.targetId }.toMutableMap()
        changes.forEach { change ->
            val decision = change.decision
            if (decision == null) {
                byTarget.remove(change.targetId)
            } else {
                val draft = change.taskChange ?: byTarget[change.targetId]?.taskChange
                byTarget[change.targetId] = ReviewDecision(change.targetId, decision, draft)
            }
        }
        return byTarget.values.sortedBy { it.targetId }
    }
}
