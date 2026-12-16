package com.heymoa.project.infra.persistence

import com.heymoa.analysis.domain.MeetingReviewItemRecord
import com.heymoa.analysis.infra.persistence.MeetingReviewItemJpaRepository
import com.heymoa.analysis.infra.persistence.QMeetingReviewItemEntity
import com.heymoa.analysis.infra.persistence.projectIncluded
import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.project.domain.ProjectDecision
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.project.infra.persistence.QKnowledgeRelationEntity.Companion.knowledgeRelationEntity
import com.heymoa.shared.domain.ProposalKind
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import com.heymoa.analysis.infra.persistence.QMeetingReviewEntity.Companion.meetingReviewEntity as meetingReview
import com.heymoa.project.infra.persistence.QMeetingApprovalEntity.Companion.meetingApprovalEntity as meetingApproval

interface ProjectTaskJpaRepository : JpaRepository<ProjectTaskEntity, String> {
    fun findByProjectIdAndId(projectId: String, id: String): ProjectTaskEntity?
}

interface ProjectTaskRevisionJpaRepository : JpaRepository<ProjectTaskRevisionEntity, String>

interface ProjectDecisionJpaRepository : JpaRepository<ProjectDecisionEntity, String> {
    fun findByProjectIdAndId(projectId: String, id: String): ProjectDecisionEntity?
}

interface ProjectDecisionRevisionJpaRepository : JpaRepository<ProjectDecisionRevisionEntity, String>

interface KnowledgeRelationJpaRepository : JpaRepository<KnowledgeRelationEntity, String>

@Repository
class ProjectKnowledgeRepositoryImpl(
    private val tasks: ProjectTaskJpaRepository,
    private val revisions: ProjectTaskRevisionJpaRepository,
    private val relations: KnowledgeRelationJpaRepository,
    private val nodes: MeetingReviewItemJpaRepository,
    private val decisions: ProjectDecisionJpaRepository,
    private val decisionRevisions: ProjectDecisionRevisionJpaRepository,
    private val query: JPAQueryFactory,
) : ProjectKnowledgeRepository {
    override fun findNode(projectId: String, itemId: String): MeetingReviewItemRecord? {
        val node = QMeetingReviewItemEntity("node")
        return query.select(node).from(meetingReview).join(meetingReview.records, node)
            .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
            .where(
                meetingApproval.projectId.eq(projectId),
                node.itemId.eq(itemId),
                node.projectIncluded(),
                node.kind.ne(ProposalKind.ACTION_ITEM),
            )
            .fetchOne()
            ?.toDomain()
    }

    override fun saveNode(node: MeetingReviewItemRecord) {
        requireNotNull(nodes.findById(node.itemId).orElse(null)) { "노드가 없습니다: itemId=${node.itemId}" }
            .reflectEnd(node)
    }

    override fun findDecision(projectId: String, decisionId: String): ProjectDecision? =
        decisions.findByProjectIdAndId(projectId, decisionId)?.toDomain()

    override fun saveDecision(decision: ProjectDecision, approvalVersion: Long) {
        val entity = decisions.findByIdOrNull(decision.id) ?: ProjectDecisionEntity.from(decision)
        entity.reflect(decision, approvalVersion)
        decisions.save(entity)
    }

    override fun saveDecisionRevision(decision: ProjectDecision, changedBy: String?) {
        decisionRevisions.save(
            ProjectDecisionRevisionEntity(decision.id, decision.revision, decision.content, changedBy),
        )
    }

    override fun findTask(projectId: String, taskId: String): ProjectTask? =
        tasks.findByProjectIdAndId(projectId, taskId)?.toDomain()

    override fun saveTask(task: ProjectTask): ProjectTask {
        val entity = task.id
            ?.let { id -> requireNotNull(tasks.findByIdOrNull(id)) { "할 일이 없습니다: id=$id" } }
            ?.also { it.reflect(task) }
            ?: ProjectTaskEntity.from(task)
        return tasks.save(entity).toDomain()
    }

    override fun saveTaskRevision(revision: ProjectTaskRevision): ProjectTaskRevision =
        revisions.save(ProjectTaskRevisionEntity.from(revision)).toDomain()

    override fun saveRelation(relation: KnowledgeRelation): KnowledgeRelation {
        val entity = relation.id
            ?.let { id -> requireNotNull(relations.findByIdOrNull(id)) { "관계가 없습니다: id=$id" } }
            ?.also { it.reflect(relation) }
            ?: KnowledgeRelationEntity.from(relation)
        return relations.save(entity).toDomain()
    }

    override fun findOpenLedgerRelations(
        approvalId: String,
        source: KnowledgeEndpoint,
        target: KnowledgeEndpoint,
        kind: String,
    ): List<KnowledgeRelation> {
        val r = knowledgeRelationEntity
        return query.selectFrom(r)
            .where(
                r.approvalId.eq(approvalId),
                r.source.eq(KnowledgeEndpointEmbeddable.from(source)),
                r.target.eq(KnowledgeEndpointEmbeddable.from(target)),
                r.kind.eq(kind),
                r.reason.isNull,
                r.endedAt.isNull,
            )
            .fetch()
            .map { it.toDomain() }
    }

    override fun approvedEndpoints(noteId: String): Map<String, KnowledgeEndpoint> {
        val record = QMeetingReviewItemEntity("record")
        return query.select(record.originalProposalRef.proposalId, record.itemId, record.kind, record.taskId)
            .from(meetingReview).join(meetingReview.records, record)
            .where(meetingReview.noteId.eq(noteId), meetingReview.approvalId.isNotNull, record.projectIncluded())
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
