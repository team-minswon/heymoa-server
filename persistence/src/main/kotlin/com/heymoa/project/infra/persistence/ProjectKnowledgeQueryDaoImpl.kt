package com.heymoa.project.infra.persistence

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.dto.KnowledgeNodeOrigin
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.analysis.infra.persistence.QMeetingReviewItemEntity
import com.heymoa.analysis.infra.persistence.QReviewCitationEmbeddable
import com.heymoa.analysis.infra.persistence.projectIncluded
import com.heymoa.analysis.infra.persistence.recordOnly
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity
import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.dto.KnowledgeChange
import com.heymoa.project.application.dto.KnowledgeSources
import com.heymoa.project.application.dto.MeetingRecordChange
import com.heymoa.project.application.dto.ProjectKnowledgeEvidence
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeRelation
import com.heymoa.project.application.dto.RelationDirection
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.ProposalKind
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.core.types.dsl.CaseBuilder
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import com.heymoa.analysis.infra.persistence.QMeetingReviewEntity.Companion.meetingReviewEntity as meetingReview
import com.heymoa.project.infra.persistence.QKnowledgeRelationEntity.Companion.knowledgeRelationEntity as knowledgeRelation
import com.heymoa.project.infra.persistence.QMeetingApprovalEntity.Companion.meetingApprovalEntity as meetingApproval
import com.heymoa.project.infra.persistence.QProjectDecisionEntity.Companion.projectDecisionEntity as projectDecision
import com.heymoa.project.infra.persistence.QProjectEntity.Companion.projectEntity as project
import com.heymoa.project.infra.persistence.QProjectTaskEntity.Companion.projectTaskEntity as projectTask
import com.heymoa.project.infra.persistence.QProjectTaskRevisionEntity.Companion.projectTaskRevisionEntity as projectTaskRevision
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

@Repository
class ProjectKnowledgeQueryDaoImpl(
    private val query: JPAQueryFactory,
    private val assignees: AssigneeHandler,
    private val entityManager: EntityManager,
) : ProjectKnowledgeQueryDao {
    private val node = QMeetingReviewItemEntity("node")
    private val citation = QReviewCitationEmbeddable("citation")
    private val decision = projectDecision
    private val nodeRevision = decision.revision.coalesce(node.revision)
    private val nodeContent = decision.content.coalesce(node.content)
    private val task = projectTask
    private val relation = knowledgeRelation

    override fun items(projectId: String): List<ProjectKnowledgeItem> =
        merge(nodes(projectId, currentOnly = false), tasks(projectId, currentOnly = false), limit = null)

    override fun itemPage(
        projectId: String,
        currentOnly: Boolean,
        after: String?,
        limit: Int,
        kind: ProposalKind?,
        noteIds: Set<String>?,
        withEvidence: Boolean,
    ): List<ProjectKnowledgeItem> {
        val nodes = if (kind.readsNodes()) {
            nodes(
                projectId,
                currentOnly,
                after,
                limit,
                kind = kind,
                noteIds = noteIds,
                withEvidence = withEvidence,
            )
        } else {
            emptyList()
        }
        val tasks = if (kind.readsTasks()) {
            tasks(
                projectId,
                currentOnly,
                after,
                limit,
                withEvidence = withEvidence,
            )
        } else {
            emptyList()
        }
        return merge(nodes, tasks, limit)
    }

    override fun rankedNodes(
        projectId: String,
        references: List<KnowledgeReference>,
        currentOnly: Boolean,
        kind: ProposalKind?,
        noteIds: Set<String>?,
        limit: Int,
    ): List<ProjectKnowledgeItem> {
        if (references.isEmpty()) return emptyList()
        return nodes(
            projectId,
            currentOnly,
            limit = limit,
            kind = kind,
            noteIds = noteIds,
            withEvidence = false,
            references = references,
        )
    }

    override fun changes(projectId: String, since: Long?, after: String?, limit: Int): List<KnowledgeChange> {
        val ender = QMeetingApprovalEntity("ender")
        val revision = projectTaskRevision
        val nodes = query.select(node.itemId, node.endedAt).from(meetingReview).join(meetingReview.records, node)
            .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
            .where(
                nodeScope(projectId),
                after?.let { node.itemId.gt(it) },
                since?.let {
                    meetingApproval.approvalVersion.gt(it).or(
                        node.endedByApprovalId.`in`(
                            JPAExpressions.select(ender.id).from(ender)
                                .where(ender.projectId.eq(projectId), ender.approvalVersion.gt(it)),
                        ),
                    ).or(
                        node.itemId.`in`(
                            JPAExpressions.select(decision.id).from(decision)
                                .where(decision.projectId.eq(projectId), decision.approvalVersion.gt(it)),
                        ),
                    )
                },
            )
            .orderBy(node.itemId.asc()).limit(limit.toLong()).fetch()
            .map { KnowledgeChange(requireNotNull(it.get(node.itemId)), it.get(node.endedAt) != null) }
        val direct = query.select(decision.id, decision.endedAt).from(decision)
            .where(
                directScope(projectId),
                after?.let { decision.id.gt(it) },
                since?.let { decision.approvalVersion.gt(it) },
            )
            .orderBy(decision.id.asc()).limit(limit.toLong()).fetch()
            .map { KnowledgeChange(requireNotNull(it.get(decision.id)), it.get(decision.endedAt) != null) }
        val tasks = query.select(task.id).from(task)
            .where(
                task.projectId.eq(projectId),
                after?.let { task.id.gt(it) },
                since?.let {
                    JPAExpressions.selectOne().from(revision)
                        .where(revision.taskId.eq(task.id), revision.approvalVersion.gt(it)).exists()
                },
            )
            .orderBy(task.id.asc()).limit(limit.toLong()).fetch()
            .map { KnowledgeChange(requireNotNull(it), false) }
        val deleted = entityManager.createNativeQuery(
            "SELECT item_id, ended FROM project_knowledge_deletion_changes WHERE project_id = :projectId" +
                (if (since == null) "" else " AND approval_version > :since") +
                (if (after == null) "" else " AND item_id > :after") + " ORDER BY item_id",
        ).setParameter("projectId", projectId).also {
            if (since != null) it.setParameter("since", since)
            if (after != null) it.setParameter("after", after)
        }.setMaxResults(limit).resultList.map {
            val row = it as Array<*>
            KnowledgeChange(row[0] as String, row[1] as Boolean)
        }
        return (nodes + direct + tasks + deleted).distinctBy { it.itemId }.sortedBy { it.itemId }.take(limit)
    }

    override fun meetingRecordChanges(
        projectId: String,
        since: Long,
        after: String?,
        limit: Int,
    ): List<MeetingRecordChange> = query.select(node, meetingReview.noteId, meetingApproval.approvalVersion)
        .from(meetingReview).join(meetingReview.records, node)
        .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
        .where(
            meetingApproval.projectId.eq(projectId),
            meetingApproval.approvalVersion.gt(since),
            node.recordOnly(),
            after?.let { node.itemId.gt(it) },
        )
        .orderBy(node.itemId.asc()).limit(limit.toLong()).fetch()
        .map { row ->
            val item = requireNotNull(row.get(node)).toDomain()
            MeetingRecordChange(
                itemId = item.itemId,
                revision = item.revision,
                noteId = requireNotNull(row.get(meetingReview.noteId)),
                approvalVersion = requireNotNull(row.get(meetingApproval.approvalVersion)),
                kind = item.kind,
                content = item.content,
                assignee = item.assignee,
                due = item.due,
                evidence = item.citations.map { it.segmentId }.sorted(),
            )
        }

    override fun unversionedCeiling(projectId: String, current: Long): Long {
        val revision = projectTaskRevision
        val member = revision.changedBy.isNotNull.and(
            revision.taskId.`in`(JPAExpressions.select(task.id).from(task).where(task.projectId.eq(projectId))),
        )
        val unversioned = query.selectOne().from(revision).where(member, revision.approvalVersion.isNull).fetchFirst()
        if (unversioned == null) return 0
        val firstVersioned = query.select(revision.approvalVersion.min()).from(revision)
            .where(member, revision.approvalVersion.isNotNull).fetchOne()
        return firstVersioned?.let { it - 1 } ?: current
    }

    override fun itemExists(
        projectId: String,
        itemId: String,
        currentOnly: Boolean,
        kind: ProposalKind?,
        noteIds: Set<String>?,
    ): Boolean = (kind.readsNodes() && nodeExists(projectId, itemId, currentOnly, kind, noteIds)) ||
        (kind.readsDirect(noteIds) && directExists(projectId, itemId, currentOnly)) ||
        (kind.readsTasks() && taskExists(projectId, itemId))

    private fun nodeExists(
        projectId: String,
        itemId: String,
        currentOnly: Boolean,
        kind: ProposalKind?,
        noteIds: Set<String>?,
    ) = query.selectOne().from(meetingReview).join(meetingReview.records, node)
        .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
        .where(
            nodeScope(projectId),
            noteIds?.let { meetingReview.noteId.`in`(it) },
            node.itemId.eq(itemId),
            if (currentOnly) node.endedAt.isNull else null,
            kind?.let { node.kind.eq(it) },
        )
        .fetchFirst() != null

    private fun directExists(projectId: String, itemId: String, currentOnly: Boolean) = query.selectOne().from(decision)
        .where(
            directScope(projectId),
            decision.id.eq(itemId),
            if (currentOnly) decision.endedAt.isNull else null,
        ).fetchFirst() != null

    private fun taskExists(projectId: String, itemId: String) =
        query.selectOne().from(task).where(task.projectId.eq(projectId), task.id.eq(itemId)).fetchFirst() != null

    private fun ProposalKind?.readsNodes() = this != ProposalKind.ACTION_ITEM

    private fun ProposalKind?.readsDirect(noteIds: Set<String>?) =
        noteIds == null && (this == null || this == ProposalKind.DECISION)

    private fun ProposalKind?.readsTasks() = this == null || this == ProposalKind.ACTION_ITEM

    override fun existingItemIds(projectId: String, itemIds: Collection<String>, noteIds: Set<String>?): Set<String> {
        if (itemIds.isEmpty()) return emptySet()
        val nodeIds = query.select(node.itemId).from(meetingReview).join(meetingReview.records, node)
            .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
            .where(
                nodeScope(projectId),
                node.itemId.`in`(itemIds),
                noteIds?.let {
                    meetingReview.noteId.`in`(it)
                },
            ).fetch()
        val taskIds = query.select(task.id).from(task)
            .where(task.projectId.eq(projectId), task.id.`in`(itemIds)).fetch()
        val directIds = if (noteIds == null) {
            query.select(decision.id).from(decision).where(directScope(projectId), decision.id.`in`(itemIds)).fetch()
        } else {
            emptyList()
        }
        return (nodeIds + taskIds + directIds).filterNotNull().toSet()
    }

    override fun itemsByIds(
        projectId: String,
        itemIds: Collection<String>,
        withEvidence: Boolean,
        noteIds: Set<String>?,
    ): List<ProjectKnowledgeItem> {
        if (itemIds.isEmpty()) return emptyList()
        return merge(
            nodes(projectId, currentOnly = false, ids = itemIds, withEvidence = withEvidence, noteIds = noteIds),
            tasks(projectId, currentOnly = false, ids = itemIds, withEvidence = withEvidence),
            limit = null,
        )
    }

    override fun nodeOrigins(projectId: String, itemIds: Collection<String>): List<KnowledgeNodeOrigin> {
        if (itemIds.isEmpty()) return emptyList()
        val meeting = query.select(
            QKnowledgeNodeOriginRow(
                node.itemId,
                nodeRevision,
                node.kind,
                nodeContent,
                meetingReview.noteId,
                noteEntity.title,
                meetingApproval.createdAt,
                node.endedAt,
                node.originalProposalRef.proposalId,
                node.originalProposalRef.revision,
            ),
        ).from(meetingReview).join(meetingReview.records, node)
            .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
            .leftJoin(noteEntity).on(noteEntity.id.eq(meetingReview.noteId))
            .leftJoin(decision).on(decision.id.eq(node.itemId))
            .where(nodeScope(projectId), node.itemId.`in`(itemIds))
            .fetch()
            .map { it.toProjection() }
        val direct = query.selectFrom(decision).where(directScope(projectId), decision.id.`in`(itemIds)).fetch().map {
            KnowledgeNodeOrigin(
                it.id,
                it.revision,
                ProposalKind.DECISION,
                it.content,
                null,
                null,
                it.createdAt,
                it.endedAt,
                null,
            )
        }
        return meeting + direct
    }

    override fun taskOrigins(projectId: String, taskIds: Collection<String>): Map<String, ReviewOriginalProposalRef> {
        if (taskIds.isEmpty()) return emptyMap()
        return query.select(node.taskId, node.originalProposalRef.proposalId, node.originalProposalRef.revision)
            .from(meetingReview).join(meetingReview.records, node)
            .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
            .where(
                meetingApproval.projectId.eq(projectId),
                node.taskId.`in`(taskIds),
                node.originalProposalRef.proposalId.isNotNull,
            )
            .fetch()
            .associate {
                requireNotNull(it.get(node.taskId)) to ReviewOriginalProposalRef(
                    requireNotNull(it.get(node.originalProposalRef.proposalId)),
                    requireNotNull(it.get(node.originalProposalRef.revision)),
                )
            }
    }

    private fun merge(nodes: List<ProjectKnowledgeItem>, tasks: List<ProjectKnowledgeItem>, limit: Int?) =
        (nodes + tasks).sortedBy { it.reference.itemId }.let { if (limit == null) it else it.take(limit) }

    private fun nodeScope(projectId: String): BooleanExpression = meetingApproval.projectId.eq(projectId)
        .and(node.projectIncluded())
        .and(node.kind.ne(ProposalKind.ACTION_ITEM))

    private fun directScope(projectId: String): BooleanExpression =
        decision.projectId.eq(projectId).and(decision.fromMeeting.isFalse)

    private fun nodes(
        projectId: String,
        currentOnly: Boolean,
        after: String? = null,
        limit: Int? = null,
        ids: Collection<String>? = null,
        withEvidence: Boolean = true,
        kind: ProposalKind? = null,
        noteIds: Set<String>? = null,
        references: List<KnowledgeReference>? = null,
    ): List<ProjectKnowledgeItem> {
        val conditions = references?.map { node.itemId.eq(it.itemId).and(nodeRevision.eq(it.revision)) }
        val order = if (conditions == null) {
            node.itemId.asc()
        } else {
            var rank = CaseBuilder().`when`(conditions.first()).then(0)
            conditions.drop(1).forEachIndexed { index, condition -> rank = rank.`when`(condition).then(index + 1) }
            rank.otherwise(conditions.size).asc()
        }
        val select = query
            .select(QKnowledgeNodeRow(node.itemId, nodeRevision, node.kind, nodeContent, node.endedAt))
            .from(meetingReview).join(meetingReview.records, node)
            .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
            .leftJoin(decision).on(decision.id.eq(node.itemId))
            .where(
                nodeScope(projectId),
                conditions?.reduce(BooleanExpression::or),
                noteIds?.let { meetingReview.noteId.`in`(it) },
                if (currentOnly) node.endedAt.isNull else null,
                after?.let { node.itemId.gt(it) },
                ids?.let { node.itemId.`in`(it) },
                kind?.let { node.kind.eq(it) },
            )
            .orderBy(order)
        val meetingRows = (if (limit == null) select else select.limit(limit.toLong())).fetch()
        val direct = if (kind.readsDirect(noteIds)) {
            directRows(projectId, currentOnly, after, limit, ids, references)
        } else {
            emptyList()
        }
        val ranks = references?.withIndex()?.associate { (index, reference) -> reference.itemId to index }
        val rows = if (direct.isEmpty()) {
            meetingRows
        } else {
            (meetingRows + direct)
                .sortedWith(compareBy({ ranks?.get(it.itemId) ?: 0 }, { it.itemId }))
                .let { if (limit == null) it else it.take(limit) }
        }
        val wholeProject = ids == null && limit == null
        val evidenceScope = if (wholeProject) nodeScope(projectId) else node.itemId.`in`(rows.map { it.itemId })
        val evidence = if (withEvidence && rows.isNotEmpty()) nodeEvidence(evidenceScope) else emptyMap()
        return rows.map { row ->
            ProjectKnowledgeItem(
                KnowledgeReference(row.itemId, row.revision),
                row.kind,
                row.content,
                row.endedAt == null,
                null,
                null,
                null,
                evidence[row.itemId].orEmpty(),
            )
        }
    }

    private fun directRows(
        projectId: String,
        currentOnly: Boolean,
        after: String?,
        limit: Int?,
        ids: Collection<String>?,
        references: List<KnowledgeReference>?,
    ): List<KnowledgeNodeRow> {
        val select = query
            .select(
                QKnowledgeNodeRow(
                    decision.id,
                    decision.revision,
                    Expressions.constant(ProposalKind.DECISION),
                    decision.content,
                    decision.endedAt,
                ),
            )
            .from(decision)
            .where(
                directScope(projectId),
                references?.map { decision.id.eq(it.itemId).and(decision.revision.eq(it.revision)) }
                    ?.reduce(BooleanExpression::or),
                if (currentOnly) decision.endedAt.isNull else null,
                after?.let { decision.id.gt(it) },
                ids?.let { decision.id.`in`(it) },
            )
            .orderBy(decision.id.asc())
        return (if (limit == null || references != null) select else select.limit(limit.toLong())).fetch()
    }

    private fun nodeEvidence(where: BooleanExpression): Map<String, List<String>> =
        query.select(node.itemId, citation.segmentId)
            .from(meetingReview).join(meetingReview.records, node).join(node.citations, citation)
            .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
            .where(where).fetch()
            .groupBy({ requireNotNull(it.get(node.itemId)) }, { requireNotNull(it.get(citation.segmentId)) })
            .mapValues { (_, segments) -> segments.distinct().sorted() }

    private fun tasks(
        projectId: String,
        currentOnly: Boolean,
        after: String? = null,
        limit: Int? = null,
        ids: Collection<String>? = null,
        withEvidence: Boolean = true,
    ): List<ProjectKnowledgeItem> {
        val select = query
            .select(
                QProjectTaskRow(
                    task.id,
                    task.revision,
                    task.content,
                    task.taskStatus,
                    task.assignee,
                    task.due,
                ),
            )
            .from(task)
            .where(
                task.projectId.eq(projectId),
                after?.let { task.id.gt(it) },
                ids?.let { task.id.`in`(it) },
            )
            .orderBy(task.id.asc())
        val rows = (if (limit == null) select else select.limit(limit.toLong())).fetch()
        val evidence = if (withEvidence && rows.isNotEmpty()) taskEvidence(rows.map { it.id }) else emptyMap()
        val workspaceId = query.select(project.workspaceId).from(project).where(project.id.eq(projectId)).fetchOne()
        val resolved = assignees.resolve(rows.mapNotNull { it.assignee?.toDomain() }, workspaceId)
        return rows.map { row ->
            ProjectKnowledgeItem(
                KnowledgeReference(row.id, row.revision),
                ProposalKind.ACTION_ITEM,
                row.content,
                true,
                row.taskStatus,
                row.assignee?.toDomain()?.let(resolved::get),
                row.due,
                evidence[row.id].orEmpty(),
            )
        }
    }

    private fun taskEvidence(taskIds: List<String>): Map<String, List<String>> =
        query.select(node.taskId, citation.segmentId)
            .from(node).join(node.citations, citation)
            .where(node.taskId.`in`(taskIds)).fetch()
            .groupBy({ requireNotNull(it.get(node.taskId)) }, { requireNotNull(it.get(citation.segmentId)) })
            .mapValues { (_, segments) -> segments.distinct().sorted() }

    override fun sources(
        workspaceId: String,
        items: Collection<KnowledgeReference>,
        relationIds: Collection<String>,
        noteIds: Collection<String>,
    ): KnowledgeSources {
        val inWorkspace = project.workspaceId.eq(workspaceId)
        val itemIds = items.map { it.itemId }.toSet()
        val nodeMeetings = if (itemIds.isEmpty()) {
            emptyList()
        } else {
            query.select(node.itemId, meetingReview.noteId).from(meetingReview).join(meetingReview.records, node)
                .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
                .join(noteEntity).on(noteEntity.id.eq(meetingReview.noteId))
                .join(project).on(project.id.eq(noteEntity.projectId))
                .where(inWorkspace, node.projectIncluded(), node.itemId.`in`(itemIds)).fetch()
                .map { requireNotNull(it.get(node.itemId)) to requireNotNull(it.get(meetingReview.noteId)) }
        }
        val taskMeetings = if (itemIds.isEmpty()) {
            emptyList()
        } else {
            query.select(node.taskId, meetingReview.noteId).from(meetingReview).join(meetingReview.records, node)
                .join(noteEntity).on(noteEntity.id.eq(meetingReview.noteId))
                .join(project).on(project.id.eq(noteEntity.projectId))
                .where(inWorkspace, node.taskId.`in`(itemIds)).fetch()
                .map { requireNotNull(it.get(node.taskId)) to requireNotNull(it.get(meetingReview.noteId)) }
        }
        val relationMeetings = if (relationIds.isEmpty()) {
            emptyMap()
        } else {
            query.select(relation.id, meetingApproval.noteId).from(relation)
                .join(meetingApproval).on(meetingApproval.id.eq(relation.approvalId))
                .join(noteEntity).on(noteEntity.id.eq(meetingApproval.noteId))
                .join(project).on(project.id.eq(noteEntity.projectId))
                .where(inWorkspace, relation.id.`in`(relationIds)).fetch()
                .associate { requireNotNull(it.get(relation.id)) to requireNotNull(it.get(meetingApproval.noteId)) }
        }
        val itemMeetings = (nodeMeetings + taskMeetings)
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, meetings) -> meetings.distinct().sorted() }
        val meetings = itemMeetings.values.flatten() + relationMeetings.values + noteIds
        val titles = if (meetings.isEmpty()) {
            emptyMap()
        } else {
            query.select(noteEntity.id, noteEntity.title).from(noteEntity)
                .join(project).on(project.id.eq(noteEntity.projectId))
                .where(inWorkspace, noteEntity.id.`in`(meetings.toSet())).fetch()
                .associate { requireNotNull(it.get(noteEntity.id)) to requireNotNull(it.get(noteEntity.title)) }
        }
        val revision = projectTaskRevision
        val revisedBy = if (items.isEmpty()) {
            emptyMap()
        } else {
            val asked = items.map { revision.taskId.eq(it.itemId).and(revision.revision.eq(it.revision)) }
                .reduce(BooleanExpression::or)
            query.select(revision.taskId, revision.changeSource).from(revision)
                .join(task).on(task.id.eq(revision.taskId))
                .join(project).on(project.id.eq(task.projectId))
                .where(inWorkspace, asked, revision.approvalId.isNull).fetch()
                .associate {
                    requireNotNull(it.get(revision.taskId)) to
                        (it.get(revision.changeSource) ?: ProjectTaskChangeSource.MEMBER)
                }
        }
        return KnowledgeSources(itemMeetings, relationMeetings, titles, revisedBy)
    }

    override fun relationsTouching(
        projectId: String,
        itemIds: Collection<String>,
        direction: RelationDirection,
        kinds: Collection<String>,
        currentOnly: Boolean,
        limit: Int,
        after: String?,
        noteIds: Set<String>?,
    ): List<ProjectKnowledgeRelation> {
        if (itemIds.isEmpty()) return emptyList()
        val r = relation
        val endpoint = when (direction) {
            RelationDirection.OUTGOING -> r.source.id.`in`(itemIds)
            RelationDirection.INCOMING -> r.target.id.`in`(itemIds)
            RelationDirection.BOTH -> r.source.id.`in`(itemIds).or(r.target.id.`in`(itemIds))
        }
        return relationsWhere(
            r.projectId.eq(projectId),
            endpoint,
            after?.let { r.id.gt(it) },
            noteIds?.let { relationWithinNotes(it) },
            if (currentOnly) endpointsCurrent() else null,
            if (kinds.isEmpty()) null else r.kind.`in`(kinds),
            limit = limit,
            withEvidence = false,
        )
    }

    private fun relationWithinNotes(noteIds: Set<String>): BooleanExpression {
        val allowedReview = com.heymoa.analysis.infra.persistence.QMeetingReviewEntity("allowedReview")
        val allowedNode = QMeetingReviewItemEntity("allowedNode")
        val allowed = JPAExpressions.select(
            allowedNode.itemId,
        ).from(allowedReview).join(allowedReview.records, allowedNode)
            .where(
                allowedReview.noteId.`in`(noteIds),
                allowedReview.approvalId.isNotNull,
                allowedNode.projectIncluded(),
            )
        val source = relation.source.kind.eq(KnowledgeEndpointKind.TASK).or(relation.source.id.`in`(allowed))
        val target = relation.target.kind.eq(KnowledgeEndpointKind.TASK).or(relation.target.id.`in`(allowed))
        val origin = JPAExpressions.selectOne().from(meetingApproval)
            .where(meetingApproval.id.eq(relation.approvalId), meetingApproval.noteId.`in`(noteIds)).exists()
        return source.and(target).and(origin)
    }

    override fun relations(projectId: String): List<ProjectKnowledgeRelation> {
        val r = relation
        return relationsWhere(r.projectId.eq(projectId), limit = null, evidenceScope = r.projectId.eq(projectId))
    }

    override fun relationsOfItem(
        projectId: String,
        itemId: String,
        after: String?,
        limit: Int,
        noteIds: Set<String>?,
        withEvidence: Boolean,
    ): List<ProjectKnowledgeRelation> {
        val r = relation
        return relationsWhere(
            r.projectId.eq(projectId),
            touches(itemId),
            after?.let { r.id.gt(it) },
            noteIds?.let { relationWithinNotes(it) },
            limit = limit,
            withEvidence = withEvidence,
        )
    }

    override fun relationOfItemExists(
        projectId: String,
        itemId: String,
        relationId: String,
        noteIds: Set<String>?,
    ): Boolean {
        val r = relation
        return query.selectOne().from(r)
            .where(
                r.projectId.eq(projectId),
                r.id.eq(relationId),
                touches(itemId),
                noteIds?.let { relationWithinNotes(it) },
            )
            .fetchFirst() != null
    }

    private fun endpointsCurrent(): BooleanExpression {
        val r = relation
        val ended = QMeetingReviewItemEntity("endedNode")
        return r.endedAt.isNull.and(
            JPAExpressions.selectOne().from(ended)
                .where(ended.itemId.eq(r.source.id).or(ended.itemId.eq(r.target.id)), ended.endedAt.isNotNull)
                .notExists(),
        ).and(
            JPAExpressions.selectOne().from(decision)
                .where(decision.id.eq(r.source.id).or(decision.id.eq(r.target.id)), decision.endedAt.isNotNull)
                .notExists(),
        )
    }

    private fun touches(itemId: String): BooleanExpression {
        val r = relation
        return r.source.id.eq(itemId).or(r.target.id.eq(itemId))
    }

    private fun relationsWhere(
        vararg where: BooleanExpression?,
        limit: Int?,
        withEvidence: Boolean = true,
        evidenceScope: BooleanExpression? = null,
    ): List<ProjectKnowledgeRelation> {
        val r = relation
        val select = query.select(
            QKnowledgeRelationRow(
                r.id, r.source.kind, r.source.id, r.target.kind, r.target.id,
                r.kind, r.label, r.definitionVersion, r.reason, r.conditions, r.endedAt,
            ),
        ).from(r).where(*where).orderBy(r.id.asc())
        val rows = (if (limit == null) select else select.limit(limit.toLong())).fetch()
        val evidenceIds =
            if (withEvidence) relationEvidence(rows.map { it.id }, evidenceScope) else emptyMap()
        val (revisions, endedNodes) = endpointStates(rows)
        return rows.map { row ->
            ProjectKnowledgeRelation(
                row.id,
                KnowledgeReference(row.sourceId, requireNotNull(revisions[row.sourceId])),
                KnowledgeReference(row.targetId, requireNotNull(revisions[row.targetId])),
                row.kind,
                row.label,
                row.definitionVersion,
                row.reason,
                row.conditions,
                row.endedAt == null && row.sourceId !in endedNodes && row.targetId !in endedNodes,
                evidenceIds[row.id].orEmpty().sorted(),
            )
        }
    }

    private fun endpointStates(rows: List<KnowledgeRelationRow>): Pair<Map<String, Long>, Set<String>> {
        val ends = rows.flatMap { listOf(it.sourceKind to it.sourceId, it.targetKind to it.targetId) }
        val nodeIds = ends.filter { it.first == KnowledgeEndpointKind.NODE }.map { it.second }.toSet()
        val taskIds = ends.filter { it.first == KnowledgeEndpointKind.TASK }.map { it.second }.toSet()
        val nodes = if (nodeIds.isEmpty()) {
            emptyList()
        } else {
            query.select(node.itemId, node.revision, node.endedAt).from(node).where(node.itemId.`in`(nodeIds)).fetch()
        }
        val decisions = if (nodeIds.isEmpty()) {
            emptyList()
        } else {
            query.select(decision.id, decision.revision, decision.endedAt).from(decision)
                .where(decision.id.`in`(nodeIds)).fetch()
        }
        val tasks = if (taskIds.isEmpty()) {
            emptyList()
        } else {
            query.select(task.id, task.revision).from(task).where(task.id.`in`(taskIds)).fetch()
                .map { requireNotNull(it.get(task.id)) to requireNotNull(it.get(task.revision)) }
        }
        val revisions =
            nodes.map { requireNotNull(it.get(node.itemId)) to requireNotNull(it.get(node.revision)) } + tasks +
                decisions.map { requireNotNull(it.get(decision.id)) to requireNotNull(it.get(decision.revision)) }
        val ended = nodes.filter { it.get(node.endedAt) != null }.map { requireNotNull(it.get(node.itemId)) } +
            decisions.filter { it.get(decision.endedAt) != null }.map { requireNotNull(it.get(decision.id)) }
        return revisions.toMap() to ended.toSet()
    }

    private fun relationEvidence(ids: List<String>, scope: BooleanExpression?): Map<String, List<String>> {
        if (ids.isEmpty() && scope == null) return emptyMap()
        val r = relation
        val evidence = Expressions.stringPath("evidence")
        return query.select(r.id, evidence).from(r).join(r.evidence, evidence)
            .where(scope ?: r.id.`in`(ids)).fetch()
            .groupBy({ requireNotNull(it.get(r.id)) }, { requireNotNull(it.get(evidence)) })
    }

    override fun evidence(projectId: String): List<ProjectKnowledgeEvidence> {
        val cited = nodeEvidence(nodeScope(projectId)).values.flatten() +
            tasks(projectId, currentOnly = false).flatMap { it.evidence } +
            relationEvidence(emptyList(), relation.projectId.eq(projectId)).values.flatten()
        return segments(cited.toSet(), projectId, after = null, limit = null)
    }

    override fun sourcePage(
        projectId: String,
        itemId: String,
        noteIds: Set<String>?,
        after: String?,
        limit: Int,
    ): List<KnowledgeNodeOrigin> = query.select(
        QKnowledgeNodeOriginRow(
            node.itemId, node.revision, node.kind, node.content, meetingReview.noteId, noteEntity.title,
            meetingApproval.createdAt,
            node.endedAt,
            node.originalProposalRef.proposalId,
            node.originalProposalRef.revision,

        ),
    ).from(meetingReview).join(meetingReview.records, node)
        .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
        .leftJoin(noteEntity).on(noteEntity.id.eq(meetingReview.noteId))
        .where(
            meetingApproval.projectId.eq(projectId),
            node.projectIncluded(),

            node.itemId.eq(itemId).or(node.taskId.eq(itemId)),
            noteIds?.let { meetingReview.noteId.`in`(it) },
            after?.let { node.itemId.gt(it) },
        ).orderBy(node.itemId.asc()).limit(limit.toLong()).fetch().map { it.toProjection() }

    override fun evidenceIdsPage(
        projectId: String,
        itemId: String,
        noteIds: Set<String>?,
        after: String?,
        limit: Int,
    ): List<String> = evidenceIds(projectId, itemId, noteIds, after, limit, null)

    override fun evidenceOfItemExists(
        projectId: String,
        itemId: String,
        evidenceId: String,
        noteIds: Set<String>?,
    ): Boolean = evidenceIds(projectId, itemId, noteIds, null, 1, evidenceId).isNotEmpty()

    private fun evidenceIds(
        projectId: String,
        itemId: String,
        noteIds: Set<String>?,
        after: String?,
        limit: Int,
        evidenceId: String?,
    ): List<String> {
        val own = query.select(citation.segmentId).distinct()
            .from(meetingReview).join(meetingReview.records, node).join(node.citations, citation)
            .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
            .join(transcriptSegment).on(transcriptSegment.id.eq(citation.segmentId))
            .join(noteEntity).on(noteEntity.id.eq(transcriptSegment.noteId))
            .where(
                meetingApproval.projectId.eq(projectId),
                node.projectIncluded(),
                noteEntity.projectId.eq(projectId),

                node.itemId.eq(itemId).or(node.taskId.eq(itemId)),
                noteIds?.let { transcriptSegment.noteId.`in`(it) },
                after?.let { citation.segmentId.gt(it) },
                evidenceId?.let { citation.segmentId.eq(it) },

            ).orderBy(citation.segmentId.asc()).limit(limit.toLong()).fetch()
        val id = Expressions.stringPath("pagedEvidence")
        val linked = query.select(id).distinct().from(relation).join(relation.evidence, id)
            .join(transcriptSegment).on(transcriptSegment.id.eq(id))
            .join(noteEntity).on(noteEntity.id.eq(transcriptSegment.noteId))
            .where(
                relation.projectId.eq(projectId),
                noteEntity.projectId.eq(projectId),
                touches(itemId),
                noteIds?.let { relationWithinNotes(it) },

                noteIds?.let { transcriptSegment.noteId.`in`(it) },
                after?.let { id.gt(it) },
                evidenceId?.let { id.eq(it) },
            ).orderBy(id.asc()).limit(limit.toLong()).fetch()
        return (own + linked).filterNotNull().distinct().sorted().take(limit)
    }

    override fun evidenceIdsOfItem(projectId: String, itemId: String): Set<String> {
        val own = nodeEvidence(nodeScope(projectId).and(node.itemId.eq(itemId))).values.flatten() +
            taskEvidence(listOf(itemId)).values.flatten()
        val r = relation
        val fromRelation = Expressions.stringPath("relationEvidence")
        val cited = query.select(fromRelation).from(r).join(r.evidence, fromRelation)
            .where(r.projectId.eq(projectId), touches(itemId)).fetch()
        return (own + cited).filterNotNull().toSet()
    }

    override fun evidenceByIds(
        projectId: String,
        evidenceIds: Collection<String>,
        after: String?,
        limit: Int,
    ): List<ProjectKnowledgeEvidence> {
        if (evidenceIds.isEmpty()) return emptyList()
        return segments(evidenceIds, projectId, after, limit)
    }

    private fun segments(
        segmentIds: Collection<String>,
        projectId: String,
        after: String?,
        limit: Int?,
    ): List<ProjectKnowledgeEvidence> {
        if (segmentIds.isEmpty()) return emptyList()
        val s = transcriptSegment
        val select = query.select(QKnowledgeEvidenceRow(s.id, s.noteId, s.text, s.startedAtMs))
            .from(s).join(noteEntity).on(noteEntity.id.eq(s.noteId))
            .where(noteEntity.projectId.eq(projectId), s.id.`in`(segmentIds), after?.let { s.id.gt(it) })
            .orderBy(s.id.asc())
        val rows = (if (limit == null) select else select.limit(limit.toLong())).fetch()
        return rows.map {
            ProjectKnowledgeEvidence(it.segmentId, it.noteId, it.segmentId, it.text, null, atMs = it.startedAtMs)
        }
    }
}
