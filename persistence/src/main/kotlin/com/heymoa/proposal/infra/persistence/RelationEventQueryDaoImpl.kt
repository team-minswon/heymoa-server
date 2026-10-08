package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.RelationEventQueryDao
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationEventType
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.proposal.infra.persistence.QProposalChangeEntity.Companion.proposalChangeEntity as proposalChange
import com.heymoa.proposal.infra.persistence.QProposalEntity.Companion.proposalEntity as proposal
import com.heymoa.proposal.infra.persistence.QRelationEventEntity.Companion.relationEventEntity as relationEvent

@Repository
class RelationEventQueryDaoImpl(private val queryFactory: JPAQueryFactory) : RelationEventQueryDao {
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
