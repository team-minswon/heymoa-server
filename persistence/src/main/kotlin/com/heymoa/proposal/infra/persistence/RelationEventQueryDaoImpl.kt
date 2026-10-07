package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.RelationEventQueryDao
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.QProposal.Companion.proposal
import com.heymoa.proposal.domain.QProposalChange.Companion.proposalChange
import com.heymoa.proposal.domain.QRelationEvent.Companion.relationEvent
import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationEventType
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class RelationEventQueryDaoImpl(private val queryFactory: JPAQueryFactory) : RelationEventQueryDao {
    override fun findAfter(noteId: String, since: Long, limit: Int): List<RelationEvent> = queryFactory
        .selectFrom(relationEvent)
        .where(relationEvent.noteId.eq(noteId), relationEvent.sequence.gt(since))
        .orderBy(relationEvent.sequence.asc())
        .limit(limit.toLong())
        .fetch()

    override fun findOpeningAndClosing(noteId: String): List<RelationEvent> = queryFactory
        .selectFrom(relationEvent)
        .where(
            relationEvent.noteId.eq(noteId),
            relationEvent.type.`in`(RelationEventType.entries.filter { it.opens != null }),
        )
        .orderBy(relationEvent.sequence.asc())
        .fetch()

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
            .toSet()
        return keys.filterTo(mutableSetOf()) { it in stored }
    }
}
