package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.RelationEventQueryDao
import com.heymoa.proposal.application.dto.ProposalRelationProjection
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationEventType
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.proposal.infra.persistence.QProposalChangeEntity.Companion.proposalChangeEntity as proposalChange
import com.heymoa.proposal.infra.persistence.QProposalEntity.Companion.proposalEntity as proposal
import com.heymoa.proposal.infra.persistence.QRelationEventEntity.Companion.relationEventEntity as relationEvent

@Repository
class RelationEventQueryDaoImpl(private val queryFactory: JPAQueryFactory) : RelationEventQueryDao {
    override fun touching(
        noteId: String,
        proposalIds: Collection<String>,
        outgoing: Boolean,
        incoming: Boolean,
        kinds: Collection<String>,
        currentOnly: Boolean,
        afterSequence: Long,
        limit: Int,
    ): List<ProposalRelationProjection> {
        if (proposalIds.isEmpty() || (!outgoing && !incoming)) return emptyList()
        val r = relationEvent
        val later = QRelationEventEntity("laterState")
        // RelationEvent.open과 같은 사건 종류만 현재 상태를 바꿉니다.
        val stateTypes = RelationEventType.entries.filter { it.opens != null }
        val current = JPAExpressions.selectOne().from(later).where(
            later.noteId.eq(r.noteId),
            later.source.proposalId.eq(r.source.proposalId),
            later.target.proposalId.eq(r.target.proposalId),
            later.kind.eq(r.kind),
            later.type.`in`(stateTypes),
            later.sequence.gt(r.sequence),
        ).notExists()
        val endpoints = (if (outgoing) r.source.proposalId.`in`(proposalIds) else Expressions.FALSE.isTrue)
            .or(if (incoming) r.target.proposalId.`in`(proposalIds) else Expressions.FALSE.isTrue)
        return queryFactory.select(QProposalRelationRow(r, current)).from(r).where(
            r.noteId.eq(noteId),
            endpoints,
            r.type.`in`(RelationEventType.entries.filter { it.opens == true }),
            if (currentOnly) current else null,
            if (kinds.isEmpty()) null else r.kind.`in`(kinds),
            r.sequence.gt(afterSequence),
        ).orderBy(r.sequence.asc()).limit(limit.toLong()).fetch().map { it.toProjection() }
    }

    override fun findAfter(noteId: String, since: Long, limit: Int): List<RelationEvent> = queryFactory
        .selectFrom(relationEvent)
        .where(relationEvent.noteId.eq(noteId), relationEvent.sequence.gt(since))
        .orderBy(relationEvent.sequence.asc())
        .limit(limit.toLong())
        .fetch()
        .map { it.toDomain() }

    override fun findOpeningAndClosing(noteId: String): List<RelationEvent> = queryFactory
        .selectFrom(relationEvent)
        .where(
            relationEvent.noteId.eq(noteId),
            relationEvent.type.`in`(RelationEventType.entries.filter { it.opens != null }),
        )
        .orderBy(relationEvent.sequence.asc())
        .fetch()
        .map { it.toDomain() }

    override fun existsByNoteId(noteId: String): Boolean = queryFactory
        .selectOne()
        .from(relationEvent)
        .where(relationEvent.noteId.eq(noteId))
        .fetchFirst() != null

    override fun findExistingRevisions(noteId: String, keys: Collection<ProposalKey>): Set<ProposalKey> {
        if (keys.isEmpty()) return emptySet()
        val stored = queryFactory
            .select(proposal.key)
            .from(proposal)
            .join(proposalChange).on(proposalChange.id.eq(proposal.originChangeId))
            .where(proposalChange.noteId.eq(noteId), proposal.key.proposalId.`in`(keys.map { it.proposalId }.toSet()))
            .fetch()
            .mapTo(mutableSetOf()) { it.toDomain() }
        return keys.filterTo(mutableSetOf()) { it in stored }
    }
}
