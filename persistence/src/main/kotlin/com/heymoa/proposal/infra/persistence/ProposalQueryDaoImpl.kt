package com.heymoa.proposal.infra.persistence

import com.heymoa.note.infra.persistence.QNoteAgendaEntity
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.proposal.application.dto.ProposalCitationRowProjection
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalChange
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.core.types.dsl.CaseBuilder
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.proposal.infra.persistence.QProposalChangeEntity.Companion.proposalChangeEntity as proposalChange
import com.heymoa.proposal.infra.persistence.QProposalCitationEntity.Companion.proposalCitationEntity as proposalCitation
import com.heymoa.proposal.infra.persistence.QProposalEntity.Companion.proposalEntity as proposal
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

@Repository
class ProposalQueryDaoImpl(private val queryFactory: JPAQueryFactory) : ProposalQueryDao {
    override fun findHeads(noteId: String): List<Proposal> = queryFactory
        .selectFrom(proposal)
        .join(proposalChange).on(proposalChange.id.eq(proposal.originChangeId))
        .where(
            proposalChange.noteId.eq(noteId),
            latest(),
        )
        .orderBy(proposal.originSequence.asc(), proposal.key.proposalId.asc())
        .fetch()
        .map { it.toDomain() }

    private fun latest(row: QProposalEntity = proposal): BooleanExpression {
        val later = QProposalEntity("laterRevision")
        return JPAExpressions.selectOne().from(later)
            .where(later.key.proposalId.eq(row.key.proposalId), later.key.revision.gt(row.key.revision))
            .notExists()
    }

    override fun page(
        noteId: String,
        currentOnly: Boolean,
        kind: ProposalKind?,
        status: ProposalStatus?,
        after: ProposalKey?,
        limit: Int,
        agendaId: String?,
        proposalIds: Collection<String>?,
    ): List<Proposal> = queryFactory.selectFrom(proposal)
        .join(proposalChange).on(proposalChange.id.eq(proposal.originChangeId))
        .where(
            proposalChange.noteId.eq(noteId),
            if (currentOnly) latest() else null,
            kind?.let { proposal.kind.eq(it) },
            status?.let { proposal.status.eq(it) },
            belongsToAgenda(noteId, agendaId),
            proposalIds?.let { proposal.key.proposalId.`in`(it) },
            after?.let {
                proposal.key.proposalId.gt(it.proposalId).or(
                    proposal.key.proposalId.eq(it.proposalId).and(proposal.key.revision.gt(it.revision)),
                )
            },
        )
        .orderBy(proposal.key.proposalId.asc(), proposal.key.revision.asc())
        .limit(limit.toLong()).fetch().map { it.toDomain() }

    private fun belongsToAgenda(noteId: String, agendaId: String?): BooleanExpression? {
        val agenda = QNoteAgendaEntity("queryAgenda")
        val retracted = QProposalEntity("retractedHead")
        return agendaId?.let {
            JPAExpressions.selectOne().from(agenda).where(
                agenda.noteId.eq(noteId),
                agenda.id.eq(it),
                agenda.proposalIds.contains(proposal.key.proposalId),
            ).exists().and(
                JPAExpressions.selectOne().from(retracted).where(
                    retracted.key.proposalId.eq(proposal.key.proposalId),
                    latest(retracted),
                    retracted.closeReason.eq(ProposalCloseReason.RETRACTED),
                ).notExists(),
            )
        }
    }

    override fun ranked(
        noteId: String,
        keys: List<ProposalKey>,
        currentOnly: Boolean,
        kind: ProposalKind?,
        status: ProposalStatus?,
        agendaId: String?,
        limit: Int,
    ): List<Proposal> {
        if (keys.isEmpty()) return emptyList()
        val conditions = keys.map {
            proposal.key.proposalId.eq(it.proposalId).and(proposal.key.revision.eq(it.revision))
        }
        var rank = CaseBuilder().`when`(conditions.first()).then(0)
        conditions.drop(1).forEachIndexed { index, condition -> rank = rank.`when`(condition).then(index + 1) }
        return queryFactory.selectFrom(proposal)
            .join(proposalChange).on(proposalChange.id.eq(proposal.originChangeId))
            .where(
                proposalChange.noteId.eq(noteId),
                conditions.reduce(BooleanExpression::or),
                if (currentOnly) latest() else null,
                kind?.let { proposal.kind.eq(it) },
                status?.let { proposal.status.eq(it) },
                belongsToAgenda(noteId, agendaId),
            ).orderBy(rank.otherwise(keys.size).asc()).limit(limit.toLong()).fetch().map { it.toDomain() }
    }

    override fun revisionsByKeys(noteId: String, keys: Collection<ProposalKey>): List<Proposal> {
        if (keys.isEmpty()) return emptyList()
        val wanted = keys.map { proposal.key.proposalId.eq(it.proposalId).and(proposal.key.revision.eq(it.revision)) }
            .reduce(BooleanExpression::or)
        return queryFactory.selectFrom(proposal)
            .join(proposalChange).on(proposalChange.id.eq(proposal.originChangeId))
            .where(proposalChange.noteId.eq(noteId), wanted)
            .limit(keys.size.toLong()).fetch().map { it.toDomain() }
    }

    override fun citationPage(
        noteId: String,
        key: ProposalKey,
        afterCitationId: String?,
        limit: Int,
    ): List<ProposalCitationRowProjection> = citationQuery()
        .where(
            transcriptSegment.noteId.eq(noteId),
            proposalCitation.key.proposal.proposalId.eq(key.proposalId),
            proposalCitation.key.proposal.revision.eq(key.revision),
            afterCitationId?.let { proposalCitation.id.gt(it) },
        )
        .orderBy(proposalCitation.id.asc())
        .limit(limit.toLong()).fetch().map { it.toProjection() }

    override fun findAllByProposalId(noteId: String, proposalId: String): List<Proposal> = queryFactory
        .selectFrom(proposal)
        .join(proposalChange).on(proposalChange.id.eq(proposal.originChangeId))
        .where(proposalChange.noteId.eq(noteId), proposal.key.proposalId.eq(proposalId))
        .orderBy(proposal.key.revision.asc())
        .fetch()
        .map { it.toDomain() }

    override fun findByOriginChangeId(changeId: Long): List<Proposal> = queryFactory
        .selectFrom(proposal)
        .where(proposal.originChangeId.eq(changeId))
        .orderBy(proposal.id.asc())
        .fetch()
        .map { it.toDomain() }

    override fun findChangesByIds(changeIds: Collection<Long>): List<ProposalChange> {
        if (changeIds.isEmpty()) return emptyList()
        return queryFactory.selectFrom(proposalChange).where(proposalChange.id.`in`(changeIds)).fetch()
            .map { it.toDomain() }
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
        return citationQuery()
            .where(proposalCitation.key.proposal.proposalId.`in`(proposalIds))
            .orderBy(
                proposalCitation.key.proposal.proposalId.asc(),
                proposalCitation.key.proposal.revision.asc(),
                transcriptSegment.sequence.asc(),
                proposalCitation.key.transcriptSegmentId.asc(),
                proposalCitation.key.role.asc(),
            )
            .fetch()
            .map { it.toProjection() }
    }

    private fun citationQuery() = queryFactory
        .select(
            QProposalCitationRow(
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
                proposalCitation.id,
            ),
        )
        .from(proposalCitation)
        .join(transcriptSegment).on(transcriptSegment.id.eq(proposalCitation.key.transcriptSegmentId))

    override fun findLastCitedSequences(proposalIds: Collection<String>): Map<String, Long> {
        if (proposalIds.isEmpty()) return emptyMap()
        return queryFactory
            .select(
                QProposalLastCitationRow(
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
