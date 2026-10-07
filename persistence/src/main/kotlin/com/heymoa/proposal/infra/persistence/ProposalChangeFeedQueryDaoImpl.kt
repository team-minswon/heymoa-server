package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.ProposalChangeFeedQueryDao
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.proposal.application.dto.ProposalChangeProjection
import com.heymoa.proposal.application.dto.ProposalChangeRevisionProjection
import com.heymoa.proposal.application.dto.ProposalCitationRef
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.proposal.infra.persistence.QProposalChangeEntity.Companion.proposalChangeEntity as proposalChange
import com.heymoa.proposal.infra.persistence.QProposalCitationEntity.Companion.proposalCitationEntity as proposalCitation
import com.heymoa.proposal.infra.persistence.QProposalEntity.Companion.proposalEntity as proposal

@Repository
class ProposalChangeFeedQueryDaoImpl(
    private val queryFactory: JPAQueryFactory,
    private val proposalQueryDao: ProposalQueryDao,
) : ProposalChangeFeedQueryDao {
    override fun findChangesAfter(noteId: String, after: Long?, limit: Int): List<ProposalChangeProjection> {
        val changes = queryFactory
            .selectFrom(proposalChange)
            .where(
                proposalChange.noteId.eq(noteId),
                after?.let { proposalChange.id.gt(it) },
                JPAExpressions.selectOne().from(proposal).where(proposal.originChangeId.eq(proposalChange.id)).exists()
                    .or(
                        JPAExpressions.selectOne().from(proposalCitation)
                            .where(proposalCitation.originChangeId.eq(proposalChange.id)).exists(),
                    ),
            )
            .orderBy(proposalChange.id.asc())
            .limit(limit.toLong())
            .fetch()
            .map { it.toDomain() }
        if (changes.isEmpty()) return emptyList()

        val changeIds = changes.map { checkNotNull(it.id) }
        val proposals = queryFactory
            .selectFrom(proposal)
            .where(proposal.originChangeId.`in`(changeIds))
            .orderBy(proposal.originChangeId.asc(), proposal.id.asc())
            .fetch()
            .map { it.toDomain() }
            .groupBy { it.originChangeId }
        val citations = proposalQueryDao
            .findCitations(
                (
                    proposals.values.flatten().map { it.key.proposalId } +
                        changes.mapNotNull { it.sourceProposalId }
                    ).toSet(),
            )
            .filter { it.originChangeId in changeIds }
            .groupBy { it.originChangeId }

        return changes.map { change ->
            val changeId = checkNotNull(change.id)
            val created = proposals[changeId].orEmpty()
            val added = citations[changeId].orEmpty()
            val revisions = created.map { revision ->
                ProposalChangeRevisionProjection(
                    proposalId = revision.key.proposalId,
                    revision = revision.key.revision,
                    kind = revision.kind,
                    status = revision.status,
                    closeReason = revision.closeReason,
                    content = revision.content,
                    originSequence = revision.originSequence,
                    citations = added.filter {
                        it.proposalId == revision.key.proposalId &&
                            it.revision == revision.key.revision
                    }
                        .map { ProposalCitationRef(it.segmentId, it.sequence, it.role, it.metadata) },
                    metadata = revision.metadata,
                )
            }
            val reaffirmed = added.filter { row ->
                created.none {
                    it.key.proposalId == row.proposalId &&
                        it.key.revision == row.revision
                }
            }
            ProposalChangeProjection(
                cursor = changeId,
                operation = change.operation,
                proposalId = change.sourceProposalId ?: created.first().key.proposalId,
                revisions = revisions,
                addedCitationsRevision = reaffirmed.firstOrNull()?.revision,
                addedCitations = reaffirmed.map {
                    ProposalCitationRef(it.segmentId, it.sequence, it.role, it.metadata)
                },
                metadata = change.metadata,
            )
        }
    }
}
