package com.heymoa.project.infra.persistence

import com.heymoa.project.application.MeetingApprovalResultQueryDao
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.MeetingApprovedItem
import com.heymoa.project.domain.QApprovedKnowledgeEvidence.Companion.approvedKnowledgeEvidence
import com.heymoa.project.domain.QApprovedKnowledgeRelation.Companion.approvedKnowledgeRelation
import com.heymoa.project.domain.QMeetingApproval.Companion.meetingApproval
import com.heymoa.project.domain.QMeetingApprovedItem
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class MeetingApprovalResultQueryDaoImpl(private val query: JPAQueryFactory) : MeetingApprovalResultQueryDao {
    override fun find(approvalId: String): MeetingApprovalResult? {
        val approvalVersion = query.select(meetingApproval.approvalVersion).from(meetingApproval)
            .where(meetingApproval.id.eq(approvalId)).fetchOne() ?: return null
        val item = QMeetingApprovedItem("item")
        val items = query.select(item.review.itemId, item.review.revision, item.approved.itemId, item.approved.revision)
            .from(meetingApproval).join(meetingApproval.approved, item)
            .where(meetingApproval.id.eq(approvalId)).orderBy(item.review.itemId.asc()).fetch()
            .map {
                MeetingApprovedItem(
                    KnowledgeReference(
                        requireNotNull(it.get(item.review.itemId)),
                        requireNotNull(it.get(item.review.revision)),
                    ),
                    KnowledgeReference(
                        requireNotNull(it.get(item.approved.itemId)),
                        requireNotNull(it.get(item.approved.revision)),
                    ),
                )
            }
        val relationIds = query.select(approvedKnowledgeRelation.id).from(approvedKnowledgeRelation)
            .where(approvedKnowledgeRelation.approvalId.eq(approvalId))
            .orderBy(approvedKnowledgeRelation.id.asc()).fetch()
        val evidenceIds = query.select(approvedKnowledgeEvidence.id).from(approvedKnowledgeEvidence)
            .where(approvedKnowledgeEvidence.approvalId.eq(approvalId))
            .orderBy(approvedKnowledgeEvidence.id.asc()).fetch()
        return MeetingApprovalResult(approvalVersion, items, relationIds, evidenceIds)
    }
}
