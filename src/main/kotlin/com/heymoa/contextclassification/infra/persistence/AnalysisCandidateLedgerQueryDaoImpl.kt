package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.AnalysisCandidateLedgerQueryDao
import com.heymoa.contextclassification.application.dto.AnalysisCandidateEvidenceLink
import com.heymoa.contextclassification.application.dto.AnalysisCandidateLedgerEntry
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.ResultSetExtractor
import org.springframework.stereotype.Repository

@Repository
class AnalysisCandidateLedgerQueryDaoImpl(private val jdbcTemplate: JdbcTemplate) : AnalysisCandidateLedgerQueryDao {
    override fun findCurrentByNoteId(noteId: String): List<AnalysisCandidateLedgerEntry> = jdbcTemplate.query(
        """
        SELECT c.id, c.current_revision_no, c.kind, c.status, c.close_reason, r.content,
               c.created_sequence, c.last_evidence_sequence, c.ai_semantic_revision_count,
               e.segment_id, s.sequence AS evidence_sequence, e.evidence_role
          FROM context_candidates c
          JOIN context_candidate_revisions r
            ON r.candidate_id = c.id AND r.revision_no = c.current_revision_no
          LEFT JOIN context_candidate_evidence e ON e.candidate_revision_id = r.id
          LEFT JOIN transcript_segments s ON s.id = e.segment_id
         WHERE c.note_id = ?
         ORDER BY c.created_sequence, c.id, e.line_no, e.id
        """.trimIndent(),
        ResultSetExtractor { rs ->
            val candidates = linkedMapOf<String, CandidateBuilder>()
            while (rs.next()) {
                val candidateId = rs.getString("id")
                val candidate = candidates.getOrPut(candidateId) {
                    CandidateBuilder(
                        candidateId = candidateId,
                        revision = rs.getLong("current_revision_no"),
                        kind = ContextCandidateKind.valueOf(rs.getString("kind")),
                        status = ContextCandidateStatus.valueOf(rs.getString("status")),
                        closeReason = rs.getString("close_reason")?.let(ContextCandidateCloseReason::valueOf),
                        content = rs.getString("content"),
                        createdSequence = rs.getLong("created_sequence"),
                        lastEvidenceSequence = rs.getLong("last_evidence_sequence"),
                        aiSemanticRevisionCount = rs.getInt("ai_semantic_revision_count"),
                    )
                }
                rs.getString("segment_id")?.let { segmentId ->
                    candidate.evidenceLinks += AnalysisCandidateEvidenceLink(
                        segmentId = segmentId,
                        sequence = rs.getLong("evidence_sequence"),
                        role = ContextEvidenceRole.valueOf(rs.getString("evidence_role")),
                    )
                }
            }
            candidates.values.map(CandidateBuilder::build)
        },
        noteId,
    ) ?: emptyList()

    private data class CandidateBuilder(
        val candidateId: String,
        val revision: Long,
        val kind: ContextCandidateKind,
        val status: ContextCandidateStatus,
        val closeReason: ContextCandidateCloseReason?,
        val content: String,
        val createdSequence: Long,
        val lastEvidenceSequence: Long,
        val aiSemanticRevisionCount: Int,
        val evidenceLinks: MutableList<AnalysisCandidateEvidenceLink> = mutableListOf(),
    ) {
        fun build() = AnalysisCandidateLedgerEntry(
            candidateId = candidateId,
            revision = revision,
            kind = kind,
            status = status,
            closeReason = closeReason,
            content = content,
            evidenceLinks = evidenceLinks,
            createdSequence = createdSequence,
            lastEvidenceSequence = lastEvidenceSequence,
            aiSemanticRevisionCount = aiSemanticRevisionCount,
        )
    }
}
