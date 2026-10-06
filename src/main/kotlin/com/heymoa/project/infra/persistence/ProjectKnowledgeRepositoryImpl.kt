package com.heymoa.project.infra.persistence

import com.heymoa.analysis.domain.MeetingReviewItemRecord
import com.heymoa.analysis.domain.QMeetingReview.Companion.meetingReview
import com.heymoa.analysis.domain.QMeetingReviewItemRecord
import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.project.domain.QKnowledgeRelation.Companion.knowledgeRelation
import com.heymoa.project.domain.QMeetingApproval.Companion.meetingApproval
import com.heymoa.proposal.domain.ProposalKind
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

interface ProjectTaskJpaRepository : JpaRepository<ProjectTask, String> {
    fun findByProjectIdAndId(projectId: String, id: String): ProjectTask?
}

interface ProjectTaskRevisionJpaRepository : JpaRepository<ProjectTaskRevision, String>

interface KnowledgeRelationJpaRepository : JpaRepository<KnowledgeRelation, String>

@Repository
class ProjectKnowledgeRepositoryImpl(
    private val tasks: ProjectTaskJpaRepository,
    private val revisions: ProjectTaskRevisionJpaRepository,
    private val relations: KnowledgeRelationJpaRepository,
    private val query: JPAQueryFactory,
) : ProjectKnowledgeRepository {
    override fun findNode(projectId: String, itemId: String): MeetingReviewItemRecord? {
        val node = QMeetingReviewItemRecord("node")
        return query.select(node).from(meetingReview).join(meetingReview.records, node)
            .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
            .where(
                meetingApproval.projectId.eq(projectId),
                node.itemId.eq(itemId),
                node.included.isTrue,
                node.kind.ne(ProposalKind.ACTION_ITEM),
            )
            .fetchOne()
    }

    override fun findTask(projectId: String, taskId: String): ProjectTask? =
        tasks.findByProjectIdAndId(projectId, taskId)

    override fun saveTask(task: ProjectTask): ProjectTask = tasks.save(task)

    override fun saveTaskRevision(revision: ProjectTaskRevision): ProjectTaskRevision = revisions.save(revision)

    override fun saveRelation(relation: KnowledgeRelation): KnowledgeRelation = relations.save(relation)

    override fun findOpenLedgerRelations(
        approvalId: String,
        source: KnowledgeEndpoint,
        target: KnowledgeEndpoint,
        kind: String,
    ): List<KnowledgeRelation> {
        val r = knowledgeRelation
        return query.selectFrom(r)
            .where(
                r.approvalId.eq(approvalId),
                r.source.eq(source),
                r.target.eq(target),
                r.kind.eq(kind),
                r.reason.isNull,
                r.endedAt.isNull,
            )
            .fetch()
    }

    override fun approvedEndpoints(noteId: String): Map<String, KnowledgeEndpoint> {
        val record = QMeetingReviewItemRecord("record")
        return query.select(record.originalProposalRef.proposalId, record.itemId, record.kind, record.taskId)
            .from(meetingReview).join(meetingReview.records, record)
            .where(meetingReview.noteId.eq(noteId), meetingReview.approvalId.isNotNull, record.included.isTrue)
            .fetch()
            .mapNotNull { row ->
                val proposalId = row.get(record.originalProposalRef.proposalId) ?: return@mapNotNull null
                val endpoint = if (row.get(record.kind) == ProposalKind.ACTION_ITEM) {
                    row.get(record.taskId)?.let { KnowledgeEndpoint(KnowledgeEndpointKind.TASK, it) }
                } else {
                    KnowledgeEndpoint(KnowledgeEndpointKind.NODE, requireNotNull(row.get(record.itemId)))
                }
                endpoint?.let { proposalId to it }
            }
            .toMap()
    }
}
