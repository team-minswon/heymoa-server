package com.heymoa.project.infra.persistence

import com.heymoa.analysis.domain.MeetingReviewItemRecord
import com.heymoa.analysis.domain.QMeetingReview.Companion.meetingReview
import com.heymoa.analysis.domain.QMeetingReviewItemRecord
import com.heymoa.note.domain.QNote.Companion.note
import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.project.domain.QKnowledgeRelation.Companion.knowledgeRelation
import com.heymoa.project.domain.QMeetingApproval.Companion.meetingApproval
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.transcription.domain.QTranscriptSegment.Companion.transcriptSegment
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

    override fun findCurrentRelationsTouching(projectId: String, endpointId: String): List<KnowledgeRelation> {
        val r = knowledgeRelation
        return query.selectFrom(r)
            .where(
                r.projectId.eq(projectId),
                r.endedAt.isNull,
                r.source.id.eq(endpointId).or(r.target.id.eq(endpointId)),
            )
            .fetch()
    }

    override fun segmentsInProject(projectId: String, segmentIds: Collection<String>): Set<String> {
        if (segmentIds.isEmpty()) return emptySet()
        val s = transcriptSegment
        return query.select(s.id).from(s).join(note).on(note.id.eq(s.noteId))
            .where(note.projectId.eq(projectId), s.id.`in`(segmentIds))
            .fetch().filterNotNull().toSet()
    }

    override fun saveTask(task: ProjectTask): ProjectTask = tasks.save(task)

    override fun saveTaskRevision(revision: ProjectTaskRevision): ProjectTaskRevision = revisions.save(revision)

    override fun saveRelation(relation: KnowledgeRelation): KnowledgeRelation = relations.save(relation)
}
