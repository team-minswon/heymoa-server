package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.AnalysisCandidateLedgerQueryDao
import com.heymoa.contextclassification.application.ProposalQueryDao
import com.heymoa.contextclassification.application.dto.AnalysisCandidateEvidenceLink
import com.heymoa.contextclassification.application.dto.AnalysisCandidateLedgerEntry
import org.springframework.stereotype.Repository

@Repository
class AnalysisCandidateLedgerQueryDaoImpl(private val proposalQueryDao: ProposalQueryDao) :
    AnalysisCandidateLedgerQueryDao {
    override fun findCurrentByNoteId(noteId: String): List<AnalysisCandidateLedgerEntry> {
        val heads = proposalQueryDao.findHeads(noteId)
        if (heads.isEmpty()) return emptyList()
        val proposalIds = heads.map { it.key.proposalId }
        val citations = proposalQueryDao.findCitations(proposalIds).groupBy { it.proposalId }
        val lastCited = proposalQueryDao.findLastCitedSequences(proposalIds)
        return heads.map { head ->
            val own = citations[head.key.proposalId].orEmpty()
            AnalysisCandidateLedgerEntry(
                candidateId = head.key.proposalId,
                revision = head.key.revision,
                kind = head.kind,
                status = head.status,
                closeReason = head.closeReason,
                content = head.content,
                evidenceLinks = own.filter { it.revision == head.key.revision }
                    .map { AnalysisCandidateEvidenceLink(it.segmentId, it.sequence, it.role) },
                createdSequence = head.originSequence,
                lastEvidenceSequence = lastCited[head.key.proposalId] ?: head.originSequence,
                aiSemanticRevisionCount = (head.key.revision - 1).toInt(),
            )
        }
    }
}
