package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.ContextCandidateViewerQueryDao
import com.heymoa.contextclassification.application.dto.ContextCandidateEvidenceProjection
import com.heymoa.contextclassification.application.dto.ContextCandidateOperation
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionHistoryProjection
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionProjection
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionSource
import com.heymoa.contextclassification.application.dto.ContextCandidateViewerProjection
import com.heymoa.contextclassification.application.dto.ContextClassificationAppliedRangeProjection
import com.heymoa.contextclassification.application.dto.ContextTranscriptDisplayMetadata
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.ResultSetExtractor
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

@Repository
class ContextCandidateViewerQueryDaoImpl(private val jdbcTemplate: JdbcTemplate) : ContextCandidateViewerQueryDao {
    override fun findAllByNoteId(noteId: String): ContextCandidateViewerProjection = ContextCandidateViewerProjection(
        candidates = revisions(CURRENT_REVISIONS_SQL, true, noteId),
        appliedRanges = jdbcTemplate.query(
            APPLIED_RANGES_SQL,
            { rs, _ ->
                ContextClassificationAppliedRangeProjection(
                    runKey = rs.getString("run_key"),
                    fromSequence = rs.getLong("from_sequence"),
                    toSequence = rs.getLong("to_sequence"),
                    fromStartedAtMs = rs.getLong("from_started_at_ms"),
                    toEndedAtMs = rs.getLong("to_ended_at_ms"),
                    applyStatus = ContextClassificationRunStatus.valueOf(rs.getString("status")),
                    rawDeltaSaturated = rs.getBoolean("raw_delta_saturated"),
                    semanticUnitSaturated = rs.getBoolean("semantic_unit_saturated"),
                    appliedAt = requireNotNull(rs.getObject("applied_at", OffsetDateTime::class.java)).toInstant(),
                )
            },
            noteId,
        ),
    )

    override fun findRevisionsByNoteIdAndCandidateId(
        noteId: String,
        candidateId: String,
    ): ContextCandidateRevisionHistoryProjection? {
        val revisions = revisions(HISTORY_REVISIONS_SQL, false, noteId, candidateId)
        return revisions.takeIf { it.isNotEmpty() }?.let { ContextCandidateRevisionHistoryProjection(candidateId, it) }
    }

    override fun findTranscriptDisplayMetadata(
        noteId: String,
        segmentIds: Collection<String>,
    ): List<ContextTranscriptDisplayMetadata> {
        if (segmentIds.isEmpty()) return emptyList()
        val placeholders = segmentIds.joinToString(", ") { "?" }
        return jdbcTemplate.query(
            """
            SELECT id, sequence, started_at_ms, ended_at_ms, text
              FROM transcript_segments
             WHERE note_id = ? AND id IN ($placeholders)
             ORDER BY sequence, id
            """.trimIndent(),
            { rs, _ ->
                ContextTranscriptDisplayMetadata(
                    segmentId = rs.getString("id"),
                    sequence = rs.getLong("sequence"),
                    startedAtMs = rs.getLong("started_at_ms"),
                    endedAtMs = rs.getLong("ended_at_ms"),
                    text = rs.getString("text"),
                )
            },
            noteId,
            *segmentIds.toTypedArray(),
        )
    }

    private fun revisions(
        sql: String,
        useHeadLastEvidenceSequence: Boolean,
        vararg args: String,
    ): List<ContextCandidateRevisionProjection> = jdbcTemplate.query(
        sql,
        ResultSetExtractor { rs ->
            val revisions = linkedMapOf<Pair<String, Long>, RevisionBuilder>()
            while (rs.next()) {
                val candidateId = rs.getString("candidate_id")
                val revision = rs.getLong("revision_no")
                val builder = revisions.getOrPut(candidateId to revision) {
                    RevisionBuilder(
                        candidateId = candidateId,
                        revision = revision,
                        kind = ContextCandidateKind.valueOf(rs.getString("kind")),
                        status = ContextCandidateStatus.valueOf(rs.getString("status")),
                        closeReason = rs.getString("close_reason")?.let(ContextCandidateCloseReason::valueOf),
                        content = rs.getString("content"),
                        operation = ContextCandidateOperation.valueOf(rs.getString("public_operation")),
                        revisionSource = ContextCandidateRevisionSource.valueOf(rs.getString("revision_source")),
                        createdSequence = rs.getLong("revision_created_sequence"),
                        lastEvidenceSequence = rs.getLong(
                            if (useHeadLastEvidenceSequence) {
                                "head_last_evidence_sequence"
                            } else {
                                "revision_last_evidence_sequence"
                            },
                        ),
                        aiSemanticRevisionCount = rs.getInt("ai_semantic_revision_count"),
                        resolvesCandidateId = rs.getString("resolves_candidate_id"),
                    )
                }
                rs.getString("segment_id")?.let { segmentId ->
                    builder.evidenceLinks += ContextCandidateEvidenceProjection(
                        segmentId = segmentId,
                        sequence = rs.getLong("evidence_sequence"),
                        role = ContextEvidenceRole.valueOf(rs.getString("evidence_role")),
                        text = rs.getString("segment_text"),
                        startedAtMs = rs.getLong("started_at_ms"),
                        endedAtMs = rs.getLong("ended_at_ms"),
                    )
                }
            }
            revisions.values.map(RevisionBuilder::build)
        },
        *args,
    ) ?: emptyList()

    private data class RevisionBuilder(
        val candidateId: String,
        val revision: Long,
        val kind: ContextCandidateKind,
        val status: ContextCandidateStatus,
        val closeReason: ContextCandidateCloseReason?,
        val content: String,
        val operation: ContextCandidateOperation,
        val revisionSource: ContextCandidateRevisionSource,
        val createdSequence: Long,
        val lastEvidenceSequence: Long,
        val aiSemanticRevisionCount: Int,
        val resolvesCandidateId: String?,
        val evidenceLinks: MutableList<ContextCandidateEvidenceProjection> = mutableListOf(),
    ) {
        fun build() = ContextCandidateRevisionProjection(
            candidateId = candidateId,
            revision = revision,
            kind = kind,
            status = status,
            closeReason = closeReason,
            content = content,
            operation = operation,
            revisionSource = revisionSource,
            evidenceLinks = evidenceLinks,
            createdSequence = createdSequence,
            lastEvidenceSequence = lastEvidenceSequence,
            aiSemanticRevisionCount = aiSemanticRevisionCount,
            resolvesCandidateId = resolvesCandidateId,
        )
    }

    companion object {
        private const val REVISION_COLUMNS = """
            SELECT c.id AS candidate_id,
                   r.revision_no, r.kind, r.status, r.close_reason, r.content,
                   CASE WHEN resolution_result.resolution_id IS NULL THEN operation_event.operation
                        ELSE resolution_operation.operation END AS public_operation,
                   CASE WHEN resolution_result.resolution_id IS NULL THEN NULL
                        ELSE resolution.question_candidate_id END AS resolves_candidate_id,
                   r.revision_source, r.created_sequence AS revision_created_sequence,
                   c.last_evidence_sequence AS head_last_evidence_sequence,
                   r.last_evidence_sequence AS revision_last_evidence_sequence,
                   r.ai_semantic_revision_count,
                   e.segment_id, s.sequence AS evidence_sequence, e.evidence_role,
                   s.text AS segment_text, s.started_at_ms, s.ended_at_ms
              FROM context_candidates c
              JOIN context_candidate_revisions r ON r.candidate_id = c.id
              JOIN context_operation_events operation_event
                ON operation_event.run_id = r.run_id AND operation_event.output_ordinal = r.output_ordinal
              LEFT JOIN context_resolution_results resolution_result
                ON resolution_result.result_candidate_id = r.candidate_id
               AND resolution_result.created_revision_no = r.revision_no
              LEFT JOIN context_resolutions resolution ON resolution.id = resolution_result.resolution_id
              LEFT JOIN context_operation_events resolution_operation
                ON resolution_operation.run_id = resolution.run_id
               AND resolution_operation.output_ordinal = resolution.output_ordinal
              LEFT JOIN context_candidate_evidence e ON e.candidate_revision_id = r.id
              LEFT JOIN transcript_segments s ON s.id = e.segment_id
        """

        private const val CURRENT_REVISIONS_SQL = """
            $REVISION_COLUMNS
             WHERE c.note_id = ? AND r.revision_no = c.current_revision_no
             ORDER BY c.created_sequence, c.id, s.sequence, e.segment_id, e.evidence_role
        """

        private const val HISTORY_REVISIONS_SQL = """
            $REVISION_COLUMNS
             WHERE c.note_id = ? AND c.id = ?
             ORDER BY r.revision_no, s.sequence, e.segment_id, e.evidence_role
        """

        private const val APPLIED_RANGES_SQL = """
            SELECT r.run_key, r.from_sequence, r.to_sequence, r.status, r.applied_at,
                   r.raw_delta_saturated, r.semantic_unit_saturated,
                   from_segment.started_at_ms AS from_started_at_ms,
                   to_segment.ended_at_ms AS to_ended_at_ms
              FROM context_classification_runs r
              JOIN transcript_segments from_segment
                ON from_segment.note_id = r.note_id AND from_segment.sequence = r.from_sequence
              JOIN transcript_segments to_segment
                ON to_segment.note_id = r.note_id AND to_segment.sequence = r.to_sequence
             WHERE r.note_id = ?
               AND r.status IN ('APPLIED', 'PARTIAL_RECORDED')
             ORDER BY r.from_sequence, r.to_sequence, r.run_key
        """
    }
}
