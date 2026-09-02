package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.ProposalQueryDao
import com.heymoa.contextclassification.application.dto.ProposalCitationRowProjection
import com.heymoa.contextclassification.application.dto.QProposalCitationRowProjection
import com.heymoa.contextclassification.application.dto.QProposalLastCitationProjection
import com.heymoa.contextclassification.domain.Proposal
import com.heymoa.contextclassification.domain.ProposalChange
import com.heymoa.contextclassification.domain.QProposal
import com.heymoa.contextclassification.domain.QProposal.Companion.proposal
import com.heymoa.contextclassification.domain.QProposalChange.Companion.proposalChange
import com.heymoa.contextclassification.domain.QProposalCitation.Companion.proposalCitation
import com.heymoa.transcription.domain.QTranscriptSegment.Companion.transcriptSegment
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class ProposalQueryDaoImpl(private val queryFactory: JPAQueryFactory) : ProposalQueryDao {
    override fun findHeads(noteId: String): List<Proposal> {
        val later = QProposal("later")
        return queryFactory
            .selectFrom(proposal)
            .join(proposalChange).on(proposalChange.id.eq(proposal.originChangeId))
            .where(
                proposalChange.noteId.eq(noteId),
                JPAExpressions.selectOne().from(later)
                    .where(
                        later.key.proposalId.eq(proposal.key.proposalId),
                        later.key.revision.gt(proposal.key.revision),
                    )
                    .notExists(),
            )
            .orderBy(proposal.originSequence.asc(), proposal.key.proposalId.asc())
            .fetch()
    }

    override fun findAllByProposalId(noteId: String, proposalId: String): List<Proposal> = queryFactory
        .selectFrom(proposal)
        .join(proposalChange).on(proposalChange.id.eq(proposal.originChangeId))
        .where(proposalChange.noteId.eq(noteId), proposal.key.proposalId.eq(proposalId))
        .orderBy(proposal.key.revision.asc())
        .fetch()

    override fun findByOriginChangeId(changeId: Long): List<Proposal> = queryFactory
        .selectFrom(proposal)
        .where(proposal.originChangeId.eq(changeId))
        .orderBy(proposal.id.asc())
        .fetch()

    override fun findChangesByIds(changeIds: Collection<Long>): List<ProposalChange> {
        if (changeIds.isEmpty()) return emptyList()
        return queryFactory.selectFrom(proposalChange).where(proposalChange.id.`in`(changeIds)).fetch()
    }

    override fun findChangeIdsByRunId(runId: String): List<Long> = queryFactory
        .select(proposalChange.id)
        .from(proposalChange)
        .where(proposalChange.runId.eq(runId))
        .orderBy(proposalChange.id.asc())
        .fetch()
        .map { checkNotNull(it) }

    override fun findCitations(proposalIds: Collection<String>): List<ProposalCitationRowProjection> {
        if (proposalIds.isEmpty()) return emptyList()
        return queryFactory
            .select(
                QProposalCitationRowProjection(
                    proposalCitation.key.proposal.proposalId,
                    proposalCitation.key.proposal.revision,
                    proposalCitation.key.transcriptSegmentId,
                    proposalCitation.key.role,
                    proposalCitation.originChangeId,
                    proposalCitation.metadata,
                    transcriptSegment.sequence,
                    transcriptSegment.text,
                    transcriptSegment.startedAtMs,
                    transcriptSegment.endedAtMs,
                ),
            )
            .from(proposalCitation)
            .join(transcriptSegment).on(transcriptSegment.id.eq(proposalCitation.key.transcriptSegmentId))
            .where(proposalCitation.key.proposal.proposalId.`in`(proposalIds))
            .orderBy(
                proposalCitation.key.proposal.proposalId.asc(),
                proposalCitation.key.proposal.revision.asc(),
                transcriptSegment.sequence.asc(),
                proposalCitation.key.transcriptSegmentId.asc(),
                proposalCitation.key.role.asc(),
            )
            .fetch()
    }

    override fun findLastCitedSequences(proposalIds: Collection<String>): Map<String, Long> {
        if (proposalIds.isEmpty()) return emptyMap()
        return queryFactory
            .select(
                QProposalLastCitationProjection(
                    proposalCitation.key.proposal.proposalId,
                    transcriptSegment.sequence.max(),
                ),
            )
            .from(proposalCitation)
            .join(transcriptSegment).on(transcriptSegment.id.eq(proposalCitation.key.transcriptSegmentId))
            .where(proposalCitation.key.proposal.proposalId.`in`(proposalIds))
            .groupBy(proposalCitation.key.proposal.proposalId)
            .fetch()
            .associate { it.proposalId to it.sequence }
    }
}
