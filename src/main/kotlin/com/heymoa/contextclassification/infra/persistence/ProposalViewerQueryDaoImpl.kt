package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.ProposalQueryDao
import com.heymoa.contextclassification.application.ProposalViewerQueryDao
import com.heymoa.contextclassification.application.TranscriptAnalysisRunQueryDao
import com.heymoa.contextclassification.application.dto.ProposalCitationProjection
import com.heymoa.contextclassification.application.dto.ProposalCitationRowProjection
import com.heymoa.contextclassification.application.dto.ProposalRevisionHistoryProjection
import com.heymoa.contextclassification.application.dto.ProposalRevisionProjection
import com.heymoa.contextclassification.application.dto.ProposalViewerProjection
import com.heymoa.contextclassification.domain.ContextCandidateOperation
import com.heymoa.contextclassification.domain.ContextCandidateRevisionSource
import com.heymoa.contextclassification.domain.Proposal
import com.heymoa.contextclassification.domain.ProposalChange
import com.heymoa.contextclassification.domain.operation.ResolveOperation
import org.springframework.stereotype.Repository

@Repository
class ProposalViewerQueryDaoImpl(
    private val proposalQueryDao: ProposalQueryDao,
    private val runQueryDao: TranscriptAnalysisRunQueryDao,
) : ProposalViewerQueryDao {
    override fun findAllByNoteId(noteId: String): ProposalViewerProjection =
        ProposalViewerProjection(project(proposalQueryDao.findHeads(noteId)), runQueryDao.findAppliedRanges(noteId))

    override fun findRevisions(noteId: String, proposalId: String): ProposalRevisionHistoryProjection? {
        val revisions = project(proposalQueryDao.findAllByProposalId(noteId, proposalId))
        return revisions.takeIf { it.isNotEmpty() }?.let { ProposalRevisionHistoryProjection(proposalId, it) }
    }

    override fun findRevisionsOfChange(changeId: Long): List<ProposalRevisionProjection> =
        project(proposalQueryDao.findByOriginChangeId(changeId), asOfChangeId = changeId)

    /**
     * [proposals] 는 명제·판 순이어야 한다. head 의 lastCitedSequence 는 그 아래 판의 인용까지 본다.
     * [asOfChangeId] 를 주면 그 변경까지의 인용만 본다 — 같은 outbox 행이 언제 중계돼도 같은 내용이어야 한다.
     */
    private fun project(proposals: List<Proposal>, asOfChangeId: Long? = null): List<ProposalRevisionProjection> {
        if (proposals.isEmpty()) return emptyList()
        val changes = proposalQueryDao.findChangesByIds(
            proposals.map {
                it.originChangeId
            }.toSet(),
        ).associateBy { it.id }
        val citations = proposalQueryDao.findCitations(
            proposals.map {
                it.key.proposalId
            }.toSet(),
        ).groupBy { it.proposalId }
        return proposals.map { revision ->
            val change = changes.getValue(revision.originChangeId)
            val own = citations[revision.key.proposalId].orEmpty()
                .filter { asOfChangeId == null || it.originChangeId <= asOfChangeId }
            ProposalRevisionProjection(
                proposalId = revision.key.proposalId,
                revision = revision.key.revision,
                kind = revision.kind,
                status = revision.status,
                closeReason = revision.closeReason,
                content = revision.content,
                operation = ContextCandidateOperation.valueOf(change.operation),
                revisionSource = ContextCandidateRevisionSource.LIVE,
                citations = own.filter { it.revision == revision.key.revision }.map(::citation),
                originSequence = revision.originSequence,
                lastCitedSequence = own.filter { it.revision <= revision.key.revision }.maxOfOrNull { it.sequence }
                    ?: revision.originSequence,
                aiSemanticRevisionCount = (revision.key.revision - 1).toInt(),
                resolvesProposalId = resolvesProposalId(revision, change),
                metadata = revision.metadata,
            )
        }
    }

    private fun resolvesProposalId(revision: Proposal, change: ProposalChange): String? =
        change.sourceProposalId?.takeIf { change.operation == ResolveOperation.name && it != revision.key.proposalId }

    private fun citation(row: ProposalCitationRowProjection) = ProposalCitationProjection(
        segmentId = row.segmentId,
        sequence = row.sequence,
        role = row.role,
        text = row.text,
        startedAtMs = row.startedAtMs,
        endedAtMs = row.endedAtMs,
        metadata = row.metadata,
    )
}
