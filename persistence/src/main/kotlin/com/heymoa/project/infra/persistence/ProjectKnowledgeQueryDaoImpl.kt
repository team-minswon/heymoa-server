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
import com.heymoa.project.infra.persistence.QProjectEntity.Companion.projectEntity as project
import com.heymoa.project.infra.persistence.QProjectTaskEntity.Companion.projectTaskEntity as projectTask
import com.heymoa.project.infra.persistence.QProjectTaskRevisionEntity.Companion.projectTaskRevisionEntity as projectTaskRevision
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

/**
 * 프로젝트 지식은 표 하나가 아니다. **노드**는 확정된 검토본의 포함 항목 중 할 일이 아닌 것이고, **할 일**은
 * `project_tasks` 다. 둘 다 TSID 라 ID 가 겹치지 않아, 두 질의를 ID 순으로 합쳐 한 목록으로 낸다.
 */
@Repository
class ProjectKnowledgeQueryDaoImpl(
    private val query: JPAQueryFactory,
    private val assignees: AssigneeHandler,
    private val entityManager: EntityManager,
) : ProjectKnowledgeQueryDao {
    private val node = QMeetingReviewItemEntity("node")
    private val citation = QReviewCitationEmbeddable("citation")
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
                    )
                },
            )
            .orderBy(node.itemId.asc()).limit(limit.toLong()).fetch()
            .map { KnowledgeChange(requireNotNull(it.get(node.itemId)), it.get(node.endedAt) != null) }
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
        return (nodes + tasks + deleted).distinctBy { it.itemId }.sortedBy { it.itemId }.take(limit)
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
            // 인용은 항목 엔티티의 컬렉션이다 — 배치 조회로 쪽마다 몇 번에 나눠 실린다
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

    private fun taskExists(projectId: String, itemId: String) =
        query.selectOne().from(task).where(task.projectId.eq(projectId), task.id.eq(itemId)).fetchFirst() != null

    private fun ProposalKind?.readsNodes() = this != ProposalKind.ACTION_ITEM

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
        return (nodeIds + taskIds).filterNotNull().toSet()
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
        return query.select(
            QKnowledgeNodeOriginRow(
                node.itemId,
                node.revision,
                node.kind,
                node.content,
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
            .where(nodeScope(projectId), node.itemId.`in`(itemIds))
            .fetch()
            .map { it.toProjection() }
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

    /** 노드의 범위. 확정된 검토본(`approval_id` 가 있음)의 포함 항목 중 할 일이 아닌 것이다. */
    private fun nodeScope(projectId: String): BooleanExpression = meetingApproval.projectId.eq(projectId)
        .and(node.projectIncluded())
        .and(node.kind.ne(ProposalKind.ACTION_ITEM))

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
        val conditions = references?.map { node.itemId.eq(it.itemId).and(node.revision.eq(it.revision)) }
        val order = if (conditions == null) {
            node.itemId.asc()
        } else {
            var rank = CaseBuilder().`when`(conditions.first()).then(0)
            conditions.drop(1).forEachIndexed { index, condition -> rank = rank.`when`(condition).then(index + 1) }
            rank.otherwise(conditions.size).asc()
        }
        val select = query
            .select(QKnowledgeNodeRow(node.itemId, node.revision, node.kind, node.content, node.endedAt))
            .from(meetingReview).join(meetingReview.records, node)
            .join(meetingApproval).on(meetingApproval.id.eq(meetingReview.approvalId))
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
        val rows = (if (limit == null) select else select.limit(limit.toLong())).fetch()
        // 프로젝트 전체를 읽을 때는 행 ID 대신 범위 조건으로 근거를 읽는다. IN 목록이 프로젝트 크기만큼 길어지지 않게.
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

    // ponytail: 할 일 ID 를 IN 으로 건다. 프로젝트 전체를 읽는 스냅샷에서 할 일이 수만 개가 되면
    // PostgreSQL 바인드 파라미터 상한에 닿는다. 그때 task.projectId 조인 조건으로 바꾼다.

    /** 할 일의 근거는 그 할 일로 편입된 검토 항목들이 인용한 발화다. */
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
        // 할 일은 편입된 검토 항목의 회의들이다. 근거([taskEvidence])와 같은 연결을 탄다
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
        // 준 판을 누가 썼나. 그 판의 이력 행이 확정 기록이 아니면 그 행의 변경 경로다(열이 생기기 전 행은 멤버). 노드 ID 는 이력
        // 표에 없어 걸리지 않는다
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
            // 확장 조회는 근거를 안 싣는다. 읽어 놓고 버리면 홉마다 조인 질의가 하나씩 헛돈다.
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

    /** 관계는 닫히지 않았고 두 끝점이 현재면 현재다. 할 일은 끝나지 않으므로 끝난 노드 끝점이 없는지만 본다. */
    private fun endpointsCurrent(): BooleanExpression {
        val r = relation
        val ended = QMeetingReviewItemEntity("endedNode")
        return r.endedAt.isNull.and(
            JPAExpressions.selectOne().from(ended)
                .where(ended.itemId.eq(r.source.id).or(ended.itemId.eq(r.target.id)), ended.endedAt.isNotNull)
                .notExists(),
        )
    }

    /** 방향을 가리지 않고 그 항목이 끝점인 관계. 두 인덱스를 각각 타고 합쳐진다. */
    private fun touches(itemId: String): BooleanExpression {
        val r = relation
        return r.source.id.eq(itemId).or(r.target.id.eq(itemId))
    }

    /**
     * [evidenceScope] 는 근거를 **행 ID 대신 이 조건으로** 읽게 한다. 프로젝트 전체를 읽는 자리가 쓴다 — 관계 수만큼
     * 바인드 파라미터를 만들면 프로젝트가 커질수록 IN 목록이 길어진다.
     *
     * **끝점 판은 조회 시점의 현재 판이다.** 관계에는 판을 저장하지 않는다. 노드는 동결 판이라 바뀌지 않고, 할 일은
     * 판이 올라도 끝나지 않은 관계가 늘 현재 판을 가리키게 한다.
     */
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

    /** 끝점마다 조회 시점의 판과, 끝난 노드 끝점의 ID 집합. 관계의 현재성은 끝난 노드에 닿지 않았는지로 정한다. */
    private fun endpointStates(rows: List<KnowledgeRelationRow>): Pair<Map<String, Long>, Set<String>> {
        val ends = rows.flatMap { listOf(it.sourceKind to it.sourceId, it.targetKind to it.targetId) }
        val nodeIds = ends.filter { it.first == KnowledgeEndpointKind.NODE }.map { it.second }.toSet()
        val taskIds = ends.filter { it.first == KnowledgeEndpointKind.TASK }.map { it.second }.toSet()
        val nodes = if (nodeIds.isEmpty()) {
            emptyList()
        } else {
            query.select(node.itemId, node.revision, node.endedAt).from(node).where(node.itemId.`in`(nodeIds)).fetch()
        }
        val tasks = if (taskIds.isEmpty()) {
            emptyList()
        } else {
            query.select(task.id, task.revision).from(task).where(task.id.`in`(taskIds)).fetch()
                .map { requireNotNull(it.get(task.id)) to requireNotNull(it.get(task.revision)) }
        }
        val revisions =
            nodes.map { requireNotNull(it.get(node.itemId)) to requireNotNull(it.get(node.revision)) } + tasks
        val ended = nodes.filter { it.get(node.endedAt) != null }.map { requireNotNull(it.get(node.itemId)) }.toSet()
        return revisions.toMap() to ended
    }

    /** [scope] 가 있으면 [ids] 대신 그 조건으로 읽는다. 둘 다 비면 읽을 것이 없다. */
    private fun relationEvidence(ids: List<String>, scope: BooleanExpression?): Map<String, List<String>> {
        if (ids.isEmpty() && scope == null) return emptyMap()
        val r = relation
        val evidence = Expressions.stringPath("evidence")
        return query.select(r.id, evidence).from(r).join(r.evidence, evidence)
            .where(scope ?: r.id.`in`(ids)).fetch()
            .groupBy({ requireNotNull(it.get(r.id)) }, { requireNotNull(it.get(evidence)) })
    }

    /**
     * 프로젝트 지식이 인용한 발화 전부. 근거 ID 는 발화 ID 이고 발화당 한 줄이다 — 같은 발화를 여러 항목이
     * 인용해도 한 번만 나온다.
     */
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
