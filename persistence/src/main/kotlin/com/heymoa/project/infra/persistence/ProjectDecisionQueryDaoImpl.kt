package com.heymoa.project.infra.persistence

import com.heymoa.analysis.infra.persistence.QMeetingReviewItemEntity
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity
import com.heymoa.project.application.ProjectDecisionQueryDao
import com.heymoa.project.application.dto.ProjectDecisionEnd
import com.heymoa.project.application.dto.ProjectDecisionLink
import com.heymoa.project.application.dto.ProjectDecisionNote
import com.heymoa.project.application.dto.ProjectDecisionResult
import com.heymoa.project.application.dto.ProjectDecisionRevisionResult
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.analysis.infra.persistence.QMeetingReviewEntity.Companion.meetingReviewEntity as meetingReview
import com.heymoa.project.infra.persistence.QMeetingApprovalEntity.Companion.meetingApprovalEntity as meetingApproval
import com.heymoa.project.infra.persistence.QProjectDecisionEntity.Companion.projectDecisionEntity as decision
import com.heymoa.project.infra.persistence.QProjectDecisionRevisionEntity.Companion.projectDecisionRevisionEntity as decisionRevision

@Repository
class ProjectDecisionQueryDaoImpl(private val query: JPAQueryFactory) : ProjectDecisionQueryDao {
    private val node = QMeetingReviewItemEntity("node")

    override fun describe(projectId: String, items: List<ProjectKnowledgeItem>): List<ProjectDecisionResult> {
        if (items.isEmpty()) return emptyList()
        val ids = items.map { it.reference.itemId }
        val stored = query.selectFrom(decision).where(decision.projectId.eq(projectId), decision.id.`in`(ids)).fetch()
            .associateBy { it.id }
        val meetings = query
            .select(
                node.itemId,
                node.endedAt,
                node.endedByApprovalId,
                meetingApproval.createdAt,
                meetingReview.noteId,
                noteEntity.title,
            )
            .from(meetingReview).join(meetingReview.records, node)
            .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
            .leftJoin(noteEntity).on(noteEntity.id.eq(meetingReview.noteId))
            .where(node.itemId.`in`(ids)).fetch()
            .associateBy { requireNotNull(it.get(node.itemId)) }
        val enders = enderNotes(
            stored.values.mapNotNull { it.endedByApprovalId } + meetings.values.mapNotNull {
                it.get(node.endedByApprovalId)
            },
        )
        val successors = contents(stored.values.mapNotNull { it.supersededBy })
        return items.map { item ->
            val id = item.reference.itemId
            val own = stored[id]
            val meeting = meetings[id]
            val endedAt = own?.endedAt ?: meeting?.get(node.endedAt)
            val ender = own?.endedByApprovalId ?: meeting?.get(node.endedByApprovalId)
            ProjectDecisionResult(
                id,
                item.reference.revision,
                item.content,
                item.current,
                own?.edited ?: false,
                own?.createdBy,
                requireNotNull(meeting?.get(meetingApproval.createdAt) ?: own?.createdAt),
                meeting?.get(meetingReview.noteId)?.let { ProjectDecisionNote(it, meeting.get(noteEntity.title)) },
                endedAt?.let {
                    ProjectDecisionEnd(
                        it,
                        own?.endedBy,
                        own?.endReason,
                        ender?.let(enders::get),
                        own?.supersededBy?.let(successors::get),
                    )
                },
            )
        }
    }

    override fun supersededBy(projectId: String, decisionId: String): List<ProjectDecisionLink> =
        query.selectFrom(decision).where(decision.projectId.eq(projectId), decision.supersededBy.eq(decisionId))
            .orderBy(decision.id.asc()).fetch().map { ProjectDecisionLink(it.id, it.content) }

    override fun revisions(decisionId: String): List<ProjectDecisionRevisionResult> =
        query.selectFrom(decisionRevision).where(decisionRevision.decisionId.eq(decisionId))
            .orderBy(decisionRevision.revision.asc()).fetch()
            .map { ProjectDecisionRevisionResult(it.revision, it.content, it.changedBy, it.createdAt) }

    private fun contents(ids: List<String>): Map<String, ProjectDecisionLink> {
        if (ids.isEmpty()) return emptyMap()
        return query.selectFrom(decision).where(decision.id.`in`(ids)).fetch()
            .associate { it.id to ProjectDecisionLink(it.id, it.content) }
    }

    private fun enderNotes(approvalIds: List<String>): Map<String, ProjectDecisionNote> {
        if (approvalIds.isEmpty()) return emptyMap()
        return query.select(meetingApproval.id, meetingApproval.noteId, noteEntity.title).from(meetingApproval)
            .leftJoin(noteEntity).on(noteEntity.id.eq(meetingApproval.noteId))
            .where(meetingApproval.id.`in`(approvalIds), meetingApproval.noteId.isNotNull).fetch()
            .associate {
                requireNotNull(it.get(meetingApproval.id)) to
                    ProjectDecisionNote(requireNotNull(it.get(meetingApproval.noteId)), it.get(noteEntity.title))
            }
    }
}
