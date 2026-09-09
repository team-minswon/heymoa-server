package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.dto.ProjectKnowledgeEvidence
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeRelation
import com.heymoa.project.application.dto.QApprovedKnowledgeEvidenceRow
import com.heymoa.project.application.dto.QApprovedKnowledgeItemRow
import com.heymoa.project.application.dto.QApprovedKnowledgeRelationRow
import com.heymoa.project.application.dto.RelationDirection
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.QApprovedKnowledgeEvidence.Companion.approvedKnowledgeEvidence
import com.heymoa.project.domain.QApprovedKnowledgeItem.Companion.approvedKnowledgeItem
import com.heymoa.project.domain.QApprovedKnowledgeRelation.Companion.approvedKnowledgeRelation
import com.heymoa.proposal.domain.ProposalKey
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class ProjectKnowledgeQueryDaoImpl(private val query: JPAQueryFactory) : ProjectKnowledgeQueryDao {
    override fun items(projectId: String): List<ProjectKnowledgeItem> {
        val i = approvedKnowledgeItem
        return itemsWhere(i.projectId.eq(projectId), limit = null, evidenceScope = i.projectId.eq(projectId))
    }

    override fun itemPage(
        projectId: String,
        currentOnly: Boolean,
        after: String?,
        limit: Int,
    ): List<ProjectKnowledgeItem> {
        val i = approvedKnowledgeItem
        return itemsWhere(
            i.projectId.eq(projectId),
            if (currentOnly) i.current.isTrue else null,
            after?.let { i.id.gt(it) },
            limit = limit,
        )
    }

    override fun itemExists(projectId: String, itemId: String, currentOnly: Boolean): Boolean {
        val i = approvedKnowledgeItem
        return query.selectOne().from(i)
            .where(i.projectId.eq(projectId), i.id.eq(itemId), if (currentOnly) i.current.isTrue else null)
            .fetchFirst() != null
    }

    override fun existingItemIds(projectId: String, itemIds: Collection<String>): Set<String> {
        if (itemIds.isEmpty()) return emptySet()
        val i = approvedKnowledgeItem
        return query.select(i.id).from(i)
            .where(i.projectId.eq(projectId), i.id.`in`(itemIds)).fetch()
            .filterNotNull().toSet()
    }

    override fun itemsByIds(
        projectId: String,
        itemIds: Collection<String>,
        withEvidence: Boolean,
    ): List<ProjectKnowledgeItem> {
        if (itemIds.isEmpty()) return emptyList()
        val i = approvedKnowledgeItem
        return itemsWhere(i.projectId.eq(projectId), i.id.`in`(itemIds), limit = null, withEvidence = withEvidence)
    }

    override fun relationsTouching(
        projectId: String,
        itemIds: Collection<String>,
        direction: RelationDirection,
        kinds: Collection<String>,
        currentOnly: Boolean,
        limit: Int,
    ): List<ProjectKnowledgeRelation> {
        if (itemIds.isEmpty()) return emptyList()
        val r = approvedKnowledgeRelation
        val endpoint = when (direction) {
            RelationDirection.OUTGOING -> r.source.itemId.`in`(itemIds)
            RelationDirection.INCOMING -> r.target.itemId.`in`(itemIds)
            RelationDirection.BOTH -> r.source.itemId.`in`(itemIds).or(r.target.itemId.`in`(itemIds))
        }
        return relationsWhere(
            r.projectId.eq(projectId),
            endpoint,
            if (currentOnly) r.current.isTrue else null,
            if (kinds.isEmpty()) null else r.kind.`in`(kinds),
            limit = limit,
            // 확장 조회는 근거를 안 싣는다. 읽어 놓고 버리면 홉마다 조인 질의가 하나씩 헛돈다.
            withEvidence = false,
        )
    }

    /**
     * [evidenceScope] 는 근거를 **행 ID 대신 이 조건으로** 읽게 한다. 프로젝트 전체를 읽는 자리가
     * 쓴다 — 항목 수만큼 바인드 파라미터를 만들면 프로젝트가 커질수록 IN 목록이 길어지고,
     * PostgreSQL 의 statement 당 파라미터 상한에 걸린다.
     */
    private fun itemsWhere(
        vararg where: BooleanExpression?,
        limit: Int?,
        withEvidence: Boolean = true,
        evidenceScope: BooleanExpression? = null,
    ): List<ProjectKnowledgeItem> {
        val i = approvedKnowledgeItem
        val select = query
            .select(
                QApprovedKnowledgeItemRow(
                    i.id,
                    i.revision,
                    i.kind,
                    i.content,
                    i.current,
                    i.taskStatus,
                    i.assigneeText,
                    i.dueText,
                ),
            )
            .from(i).where(*where).orderBy(i.id.asc())
        val rows = (if (limit == null) select else select.limit(limit.toLong())).fetch()
        val evidenceIds =
            if (withEvidence) itemEvidence(rows.map { it.itemId }, evidenceScope) else emptyMap()
        return rows.map { row ->
            ProjectKnowledgeItem(
                KnowledgeReference(row.itemId, row.revision),
                row.kind,
                row.content,
                row.current,
                row.taskStatus,
                row.assigneeText,
                row.dueText,
                evidenceIds[row.itemId].orEmpty().sorted(),
            )
        }
    }

    private fun itemEvidence(ids: List<String>, scope: BooleanExpression?): Map<String, List<String>> {
        if (ids.isEmpty()) return emptyMap()
        val i = approvedKnowledgeItem
        val evidence = Expressions.stringPath("evidence")
        return query.select(i.id, evidence).from(i).join(i.evidence, evidence)
            .where(scope ?: i.id.`in`(ids)).fetch()
            .groupBy({ requireNotNull(it.get(i.id)) }, { requireNotNull(it.get(evidence)) })
    }

    override fun relations(projectId: String): List<ProjectKnowledgeRelation> {
        val r = approvedKnowledgeRelation
        return relationsWhere(r.projectId.eq(projectId), limit = null, evidenceScope = r.projectId.eq(projectId))
    }

    override fun relationsOfItem(
        projectId: String,
        itemId: String,
        after: String?,
        limit: Int,
    ): List<ProjectKnowledgeRelation> {
        val r = approvedKnowledgeRelation
        return relationsWhere(r.projectId.eq(projectId), touches(itemId), after?.let { r.id.gt(it) }, limit = limit)
    }

    override fun relationOfItemExists(projectId: String, itemId: String, relationId: String): Boolean {
        val r = approvedKnowledgeRelation
        return query.selectOne().from(r)
            .where(r.projectId.eq(projectId), r.id.eq(relationId), touches(itemId))
            .fetchFirst() != null
    }

    /** 방향을 가리지 않고 그 항목이 끝점인 관계. 두 인덱스를 각각 타고 합쳐진다. */
    private fun touches(itemId: String): BooleanExpression {
        val r = approvedKnowledgeRelation
        return r.source.itemId.eq(itemId).or(r.target.itemId.eq(itemId))
    }

    /** [evidenceScope] 의 뜻은 [itemsWhere] 와 같다. */
    private fun relationsWhere(
        vararg where: BooleanExpression?,
        limit: Int?,
        withEvidence: Boolean = true,
        evidenceScope: BooleanExpression? = null,
    ): List<ProjectKnowledgeRelation> {
        val r = approvedKnowledgeRelation
        val select = query.select(
            QApprovedKnowledgeRelationRow(
                r.id, r.source.itemId, r.source.revision, r.target.itemId, r.target.revision,
                r.kind, r.label, r.definitionVersion, r.reason, r.conditions, r.current,
            ),
        ).from(r).where(*where).orderBy(r.id.asc())
        val rows = (if (limit == null) select else select.limit(limit.toLong())).fetch()
        val evidenceIds =
            if (withEvidence) relationEvidence(rows.map { it.id }, evidenceScope) else emptyMap()
        return rows.map { row ->
            ProjectKnowledgeRelation(
                row.id,
                KnowledgeReference(row.sourceItemId, row.sourceRevision),
                KnowledgeReference(row.targetItemId, row.targetRevision),
                row.kind,
                row.label,
                row.definitionVersion,
                row.reason,
                row.conditions,
                row.current,
                evidenceIds[row.id].orEmpty().sorted(),
            )
        }
    }

    private fun relationEvidence(ids: List<String>, scope: BooleanExpression?): Map<String, List<String>> {
        if (ids.isEmpty()) return emptyMap()
        val r = approvedKnowledgeRelation
        val evidence = Expressions.stringPath("evidence")
        return query.select(r.id, evidence).from(r).join(r.evidence, evidence)
            .where(scope ?: r.id.`in`(ids)).fetch()
            .groupBy({ requireNotNull(it.get(r.id)) }, { requireNotNull(it.get(evidence)) })
    }

    override fun evidence(projectId: String): List<ProjectKnowledgeEvidence> =
        evidenceWhere(approvedKnowledgeEvidence.projectId.eq(projectId), limit = null)

    override fun evidenceIdsOfItem(projectId: String, itemId: String): Set<String> {
        val i = approvedKnowledgeItem
        val r = approvedKnowledgeRelation
        val fromItem = Expressions.stringPath("itemEvidence")
        val fromRelation = Expressions.stringPath("relationEvidence")
        val own = query.select(fromItem).from(i).join(i.evidence, fromItem)
            .where(i.projectId.eq(projectId), i.id.eq(itemId)).fetch()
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
        val e = approvedKnowledgeEvidence
        return evidenceWhere(
            e.projectId.eq(projectId),
            e.id.`in`(evidenceIds),
            after?.let { e.id.gt(it) },
            limit = limit,
        )
    }

    private fun evidenceWhere(vararg where: BooleanExpression?, limit: Int?): List<ProjectKnowledgeEvidence> {
        val e = approvedKnowledgeEvidence
        val select = query.select(
            QApprovedKnowledgeEvidenceRow(
                e.id,
                e.noteId,
                e.segmentId,
                e.text,
                e.originalProposalRef.proposalId,
                e.originalProposalRef.revision,
            ),
        ).from(e).where(*where).orderBy(e.id.asc())
        val rows = (if (limit == null) select else select.limit(limit.toLong())).fetch()
        return rows.map { row ->
            ProjectKnowledgeEvidence(
                row.id,
                row.noteId,
                row.segmentId,
                row.text,
                row.proposalId?.let { ProposalKey(it, requireNotNull(row.proposalRevision)) },
            )
        }
    }
}
