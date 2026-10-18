package com.heymoa.project.application

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.MeetingReviewSuggestionHandler
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.domain.Project
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 이미 프로젝트를 잠근 회의 승인 안에서만 초안을 적용합니다. 승인 판은 바깥 승인 기록이 한 번만 올립니다. */
@Component
class ApplyMeetingTaskChangesHandler(
    private val knowledge: ProjectKnowledgeRepository,
    private val suggestions: MeetingReviewSuggestionHandler,
    private val assignees: AssigneeHandler,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    operator fun invoke(
        project: Project,
        noteId: String,
        included: List<MeetingReviewItem>,
        relations: MeetingRelationsResult,
        approvalId: String,
    ) {
        val chosen = included.flatMap { item ->
            item.decisions.filter { it.decision == MeetingSuggestionDecision.APPLY }.map { item to it }
        }
        if (chosen.isEmpty()) return
        if (chosen.distinctBy { it.second.targetId }.size != chosen.size) throw ProjectKnowledgeConflictException()
        val suggested = suggestions.suggestionsOf(relations, included)
        chosen.forEach { (item, decision) ->
            val target = suggested[item.itemId]?.taskChanges.orEmpty().singleOrNull {
                it.target.itemId == decision.targetId
            }
            if (target == null) throw ProjectKnowledgeConflictException()
            val draft = checkNotNull(decision.taskChange) { "반영으로 저장한 업무 변경 초안이 없습니다." }
            if (draft.expectedRevision != target.target.revision) throw ProjectKnowledgeConflictException()
            val task = knowledge.findTask(requireNotNull(project.id), decision.targetId)
                ?: throw ProjectKnowledgeConflictException()
            val sent = draft.assignee?.value
            val assignee = when {
                draft.assignee == null -> task.assignee
                sent != null && sent == assignees.shown(task.assignee) -> task.assignee
                else -> sent
            }
            val changed = task.revise(
                draft.expectedRevision,
                ProjectTask.Values(
                    task.content,
                    draft.status ?: task.taskStatus,
                    assignee,
                    if (draft.due != null) draft.due.value else task.due,
                ),
            )
            if (sent != null && !assignees.assignable(project.workspaceId, noteId, sent)) {
                throw ProjectKnowledgeItemInvalidException()
            }
            if (changed) {
                knowledge.saveTask(task)
                knowledge.saveTaskRevision(ProjectTaskRevision.byApproval(task, approvalId, project.approvalVersion))
            }
        }
    }
}
