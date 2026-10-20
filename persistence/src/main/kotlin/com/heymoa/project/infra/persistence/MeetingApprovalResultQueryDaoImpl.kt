package com.heymoa.project.infra.persistence

import com.heymoa.analysis.infra.persistence.QMeetingReviewItemEntity
import com.heymoa.analysis.infra.persistence.QReviewCitationEmbeddable
import com.heymoa.analysis.infra.persistence.projectIncluded
import com.heymoa.project.application.MeetingApprovalResultQueryDao
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.domain.MeetingApprovedItem
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.ProposalKind
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.analysis.infra.persistence.QMeetingReviewEntity.Companion.meetingReviewEntity as meetingReview
import com.heymoa.project.infra.persistence.QKnowledgeRelationEntity.Companion.knowledgeRelationEntity as knowledgeRelation
import com.heymoa.project.infra.persistence.QMeetingApprovalEntity.Companion.meetingApprovalEntity as meetingApproval

/**
 * 확정 결과를 저장된 사실에서 다시 읽는다. 검토 항목이 무엇이 됐는지는 따로 적지 않는다 — 할 일이 아닌 항목은
 * 자기 자신이 노드이고, 할 일로 편입된 항목은 그 행에 할 일과 판이 남아 있다.
 */
@Repository
class MeetingApprovalResultQueryDaoImpl(private val query: JPAQueryFactory) : MeetingApprovalResultQueryDao {
    override fun find(approvalId: String): MeetingApprovalResult? {
        val approvalVersion = query.select(meetingApproval.approvalVersion).from(meetingApproval)
            .where(meetingApproval.id.eq(approvalId)).fetchOne() ?: return null
        val item = QMeetingReviewItemEntity("item")
        val items = query.select(item.itemId, item.revision, item.kind, item.taskId, item.taskRevision)
            .from(meetingReview).join(meetingReview.records, item)
            .where(meetingReview.approvalId.eq(approvalId), item.projectIncluded())
            .orderBy(item.itemId.asc()).fetch()
            .mapNotNull {
                val review =
                    KnowledgeReference(requireNotNull(it.get(item.itemId)), requireNotNull(it.get(item.revision)))
                val taskId = it.get(item.taskId)
                when {
                    taskId != null ->
                        MeetingApprovedItem(
                            review,
                            KnowledgeReference(taskId, requireNotNull(it.get(item.taskRevision))),
                        )

                    it.get(item.kind) != ProposalKind.ACTION_ITEM -> MeetingApprovedItem(review, review)

                    else -> null
                }
            }
        val relationIds = query.select(knowledgeRelation.id).from(knowledgeRelation)
            .where(knowledgeRelation.approvalId.eq(approvalId))
            .orderBy(knowledgeRelation.id.asc()).fetch().filterNotNull()
        val citation = QReviewCitationEmbeddable("citation")
        val cited = query.select(citation.segmentId)
            .from(meetingReview).join(meetingReview.records, item).join(item.citations, citation)
            .where(meetingReview.approvalId.eq(approvalId), item.projectIncluded()).fetch()
        val relationEvidence = Expressions.stringPath("evidence")
        val relationCited = query.select(relationEvidence).from(knowledgeRelation)
            .join(knowledgeRelation.evidence, relationEvidence)
            .where(knowledgeRelation.approvalId.eq(approvalId)).fetch()
        val evidenceIds = (cited + relationCited).filterNotNull().distinct().sorted()
        return MeetingApprovalResult(approvalVersion, items, relationIds, evidenceIds)
    }
}
