package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingTaskStatusQueryDao
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.analysis.infra.persistence.QMeetingReviewEntity.Companion.meetingReviewEntity as review
import com.heymoa.analysis.infra.persistence.QMeetingReviewItemEntity.Companion.meetingReviewItemEntity as item
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity as note
import com.heymoa.project.infra.persistence.QMeetingApprovalEntity.Companion.meetingApprovalEntity as approval
import com.heymoa.project.infra.persistence.QProjectTaskEntity.Companion.projectTaskEntity as task

@Repository
class MeetingTaskStatusQueryDaoImpl(private val query: JPAQueryFactory) : MeetingTaskStatusQueryDao {
    override fun findByNoteIds(noteIds: Collection<String>): Map<String, KnowledgeTaskStatus> {
        if (noteIds.isEmpty()) return emptyMap()
        return query.select(item.originalProposalRef.proposalId, task.taskStatus)
            .from(review).join(review.records, item)
            .join(approval).on(approval.id.eq(review.approvalId))
            .join(note).on(note.id.eq(review.noteId), note.projectId.eq(approval.projectId))
            .join(task).on(task.id.eq(item.taskId), task.projectId.eq(approval.projectId))
            .where(
                review.noteId.`in`(noteIds),
                item.projectIncluded(),
                item.kind.eq(ProposalKind.ACTION_ITEM),
                item.originalProposalRef.proposalId.isNotNull,
            )
            .fetch().associate {
                requireNotNull(it.get(item.originalProposalRef.proposalId)) to requireNotNull(it.get(task.taskStatus))
            }
    }
}
