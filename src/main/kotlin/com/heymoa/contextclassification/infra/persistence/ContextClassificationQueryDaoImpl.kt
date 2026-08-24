package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.ContextClassificationQueryDao
import com.heymoa.contextclassification.application.dto.ContextCandidateHead
import com.heymoa.contextclassification.application.dto.ContextClassificationSnapshotMaterial
import com.heymoa.contextclassification.application.dto.ContextSnapshotSegment
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository

@Repository
class ContextClassificationQueryDaoImpl(private val jdbcTemplate: NamedParameterJdbcTemplate) :
    ContextClassificationQueryDao {
    override fun readSnapshot(
        noteId: String,
        afterSequence: Long,
        toSequence: Long,
        contextFromSequence: Long?,
    ): ContextClassificationSnapshotMaterial? {
        val note = jdbcTemplate.query(
            """
            SELECT n.meeting_status,
                   COALESCE(MAX(s.sequence), 0) AS max_sequence
              FROM notes n
              LEFT JOIN transcript_segments s ON s.note_id = n.id
             WHERE n.id = :noteId
             GROUP BY n.id, n.meeting_status
            """.trimIndent(),
            mapOf("noteId" to noteId),
        ) { rs, _ -> rs.getString("meeting_status") to rs.getLong("max_sequence") }.firstOrNull() ?: return null

        val fromSequence = contextFromSequence ?: afterSequence + 1
        val segments = jdbcTemplate.query(
            """
            SELECT id, sequence, text, started_at_ms, ended_at_ms
              FROM transcript_segments
             WHERE note_id = :noteId
               AND sequence BETWEEN :fromSequence AND :toSequence
             ORDER BY sequence
            """.trimIndent(),
            MapSqlParameterSource()
                .addValue("noteId", noteId)
                .addValue("fromSequence", fromSequence)
                .addValue("toSequence", toSequence),
        ) { rs, _ ->
            ContextSnapshotSegment(
                segmentId = rs.getString("id"),
                sequence = rs.getLong("sequence"),
                text = rs.getString("text"),
                startedAtMs = rs.getLong("started_at_ms"),
                endedAtMs = rs.getLong("ended_at_ms"),
            )
        }

        val candidates = jdbcTemplate.query(
            """
            SELECT c.id, c.current_revision_no, c.kind, c.status, c.close_reason,
                   r.content, c.created_sequence, c.last_evidence_sequence,
                   c.ai_semantic_revision_count
              FROM context_candidates c
              JOIN context_candidate_revisions r
                ON r.candidate_id = c.id AND r.revision_no = c.current_revision_no
             WHERE c.note_id = :noteId AND c.status = 'OPEN'
             ORDER BY c.created_sequence, c.id
            """.trimIndent(),
            mapOf("noteId" to noteId),
        ) { rs, row ->
            ContextCandidateHead(
                candidateId = rs.getString("id"),
                ordinal = row + 1,
                revisionNo = rs.getLong("current_revision_no"),
                kind = ContextCandidateKind.valueOf(rs.getString("kind")),
                status = ContextCandidateStatus.valueOf(rs.getString("status")),
                closeReason = rs.getString("close_reason")?.let(ContextCandidateCloseReason::valueOf),
                content = rs.getString("content"),
                createdSequence = rs.getLong("created_sequence"),
                lastEvidenceSequence = rs.getLong("last_evidence_sequence"),
                aiSemanticRevisionCount = rs.getInt("ai_semantic_revision_count"),
            )
        }

        val meetingEnded = note.first == "ENDED"
        return ContextClassificationSnapshotMaterial(
            schemaVersion = 1,
            noteId = noteId,
            afterSequence = afterSequence,
            toSequence = toSequence,
            maxSequence = note.second,
            meetingEnded = meetingEnded,
            boundarySequence = note.second.takeIf { meetingEnded },
            contextWindow = segments.filter { it.sequence <= afterSequence },
            batch = segments.filter { it.sequence > afterSequence },
            candidateHeads = candidates,
        )
    }
}
