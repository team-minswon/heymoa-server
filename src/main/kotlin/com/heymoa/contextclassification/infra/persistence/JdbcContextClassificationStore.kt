package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.ContextApplyInvalidException
import com.heymoa.contextclassification.application.ContextClassificationStore
import com.heymoa.contextclassification.application.ContextSnapshotStaleException
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.domain.ContextCandidateKind
import io.hypersistence.tsid.TSID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.text.Normalizer
import java.time.OffsetDateTime
import java.time.ZoneOffset

@Repository
class JdbcContextClassificationStore(private val jdbcTemplate: JdbcTemplate) : ContextClassificationStore {
    override fun createCandidate(
        noteId: String,
        runId: String,
        operationId: String,
        kind: ContextCandidateKind,
        content: String,
        evidence: List<ContextEvidence>,
        anchors: List<Int>,
        lines: Map<Int, RenderedContextLine>,
    ): String {
        validateContent(content)
        val candidateId = id()
        val createdSequence = evidence.filter { it.role.name == "SUPPORTS" }
            .minOfOrNull { line(lines, it.line).sequence }
            ?: throw ContextApplyInvalidException()
        val evidenceSequence = evidence.maxOf { line(lines, it.line).sequence }
        val now = now()
        jdbcTemplate.update(
            """INSERT INTO context_candidates
                (id, note_id, kind, status, current_revision_no, created_sequence,
                 last_evidence_sequence, ai_semantic_revision_count, created_at, updated_at)
               VALUES (?, ?, ?, 'OPEN', 1, ?, ?, 0, ?, ?)""",
            candidateId,
            noteId,
            kind.name,
            createdSequence,
            evidenceSequence,
            now,
            now,
        )
        val revisionId = insertRevision(candidateId, 1, content, runId, operationId, "CREATE")
        insertProvenance(revisionId, runId, evidence, anchors, lines)
        insertOutbox(noteId, runId, candidateId, 1)
        return candidateId
    }

    override fun reviseCandidate(
        runId: String,
        operationId: String,
        operation: String,
        candidateId: String,
        expectedRevision: Long,
        content: String?,
        closeStatus: String?,
        closeReason: String?,
        evidence: List<ContextEvidence>,
        anchors: List<Int>,
        lines: Map<Int, RenderedContextLine>,
    ) {
        val candidate = jdbcTemplate.query(
            """SELECT c.note_id, c.current_revision_no, c.status, r.content
                 FROM context_candidates c
                 JOIN context_candidate_revisions r
                   ON r.candidate_id = c.id AND r.revision_no = c.current_revision_no
                WHERE c.id = ? FOR UPDATE""",
            { rs, _ -> CandidateRow(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getString(4)) },
            candidateId,
        ).firstOrNull() ?: throw ContextApplyInvalidException()
        if (candidate.revisionNo != expectedRevision || candidate.status != "OPEN") {
            throw ContextSnapshotStaleException()
        }
        val nextRevision = expectedRevision + 1
        val nextContent = content ?: candidate.content
        validateContent(nextContent)
        val evidenceSequence = evidence.maxOfOrNull { line(lines, it.line).sequence }
        val nextStatus = closeStatus ?: "OPEN"
        jdbcTemplate.update(
            """UPDATE context_candidates
                  SET current_revision_no = ?, status = ?, close_reason = ?,
                      last_evidence_sequence = GREATEST(last_evidence_sequence, COALESCE(?, last_evidence_sequence)),
                      ai_semantic_revision_count = ai_semantic_revision_count + 1,
                      updated_at = ?
                WHERE id = ?""",
            nextRevision,
            nextStatus,
            closeReason,
            evidenceSequence,
            now(),
            candidateId,
        )
        val revisionId = insertRevision(candidateId, nextRevision, nextContent, runId, operationId, operation)
        insertProvenance(revisionId, runId, evidence, anchors, lines)
        insertOutbox(candidate.noteId, runId, candidateId, nextRevision)
    }

    override fun createResolution(
        runId: String,
        operationId: String,
        questionCandidateId: String,
        closedQuestionRevisionNo: Long,
        resultCandidateIds: List<Pair<Int, String>>,
    ) {
        val resolutionId = id()
        val now = now()
        jdbcTemplate.update(
            """INSERT INTO context_resolutions
                (id, run_id, operation_id, question_candidate_id, closed_question_revision_no, created_at, updated_at)
               VALUES (?, ?, ?, ?, ?, ?, ?)""",
            resolutionId,
            runId,
            operationId,
            questionCandidateId,
            closedQuestionRevisionNo,
            now,
            now,
        )
        resultCandidateIds.forEach { (ordinal, candidateId) ->
            jdbcTemplate.update(
                """INSERT INTO context_resolution_results
                    (resolution_id, result_ordinal, result_candidate_id, created_revision_no)
                   VALUES (?, ?, ?, 1)""",
                resolutionId,
                ordinal,
                candidateId,
            )
        }
    }

    override fun reaffirmCandidate(
        runId: String,
        candidateId: String,
        expectedRevision: Long,
        evidence: List<ContextEvidence>,
        lines: Map<Int, RenderedContextLine>,
    ) {
        val candidate = jdbcTemplate.query(
            """SELECT c.current_revision_no, c.status, r.id
                 FROM context_candidates c
                 JOIN context_candidate_revisions r
                   ON r.candidate_id = c.id AND r.revision_no = c.current_revision_no
                WHERE c.id = ? FOR UPDATE""",
            { rs, _ -> Triple(rs.getLong(1), rs.getString(2), rs.getString(3)) },
            candidateId,
        ).firstOrNull() ?: throw ContextApplyInvalidException()
        if (candidate.first != expectedRevision || candidate.second != "OPEN") {
            throw ContextSnapshotStaleException()
        }

        var lastInsertedSequence: Long? = null
        evidence.forEach { evidenceItem ->
            val line = line(lines, evidenceItem.line)
            if (evidenceItem.role.name != "REFERENCES" && line.source.name != "BATCH") {
                throw ContextApplyInvalidException()
            }
            val inserted = jdbcTemplate.update(
                """INSERT INTO context_candidate_evidence
                    (id, candidate_revision_id, segment_id, evidence_role, line_no, line_source,
                     start_offset, end_offset, rendered_text_hash, run_id, created_at, updated_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                   ON CONFLICT (candidate_revision_id, segment_id, evidence_role) DO NOTHING""",
                id(),
                candidate.third,
                line.segmentId,
                evidenceItem.role.name,
                line.line,
                line.source.name,
                line.startOffset,
                line.endOffset,
                line.renderedTextHash,
                runId,
                now(),
                now(),
            )
            if (inserted == 1) lastInsertedSequence = maxOf(lastInsertedSequence ?: 0, line.sequence)
        }
        lastInsertedSequence?.let { sequence ->
            jdbcTemplate.update(
                """UPDATE context_candidates
                      SET last_evidence_sequence = GREATEST(last_evidence_sequence, ?), updated_at = ?
                    WHERE id = ?""",
                sequence,
                now(),
                candidateId,
            )
        }
    }

    override fun saveDrop(runId: String, outputOrdinal: Int, reason: String) {
        val now = now()
        jdbcTemplate.update(
            """INSERT INTO context_run_drops (id, run_id, output_ordinal, reason, created_at, updated_at)
               VALUES (?, ?, ?, ?, ?, ?)""",
            id(),
            runId,
            outputOrdinal,
            reason,
            now,
            now,
        )
    }

    private fun insertRevision(
        candidateId: String,
        revisionNo: Long,
        content: String,
        runId: String,
        operationId: String,
        operation: String,
    ): String = id().also { revisionId ->
        val now = now()
        jdbcTemplate.update(
            """INSERT INTO context_candidate_revisions
                (id, candidate_id, revision_no, content, run_id, operation_id, operation, created_at, updated_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            revisionId,
            candidateId,
            revisionNo,
            normalizeContent(content),
            runId,
            operationId,
            operation,
            now,
            now,
        )
    }

    private fun insertProvenance(
        revisionId: String,
        runId: String,
        evidence: List<ContextEvidence>,
        anchors: List<Int>,
        lines: Map<Int, RenderedContextLine>,
    ) {
        val now = now()
        evidence.forEach { evidenceItem ->
            val line = line(lines, evidenceItem.line)
            if (evidenceItem.role.name != "REFERENCES" && line.source.name != "BATCH") {
                throw ContextApplyInvalidException()
            }
            jdbcTemplate.update(
                """INSERT INTO context_candidate_evidence
                    (id, candidate_revision_id, segment_id, evidence_role, line_no, line_source,
                     start_offset, end_offset, rendered_text_hash, run_id, created_at, updated_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                id(),
                revisionId,
                line.segmentId,
                evidenceItem.role.name,
                line.line,
                line.source.name,
                line.startOffset,
                line.endOffset,
                line.renderedTextHash,
                runId,
                now,
                now,
            )
        }
        anchors.forEach { lineNumber ->
            val line = line(lines, lineNumber)
            if (line.source.name != "WINDOW") throw ContextApplyInvalidException()
            jdbcTemplate.update(
                """INSERT INTO context_candidate_anchors
                    (id, candidate_revision_id, segment_id, line_no, line_source, start_offset,
                     end_offset, rendered_text_hash, run_id, created_at, updated_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                id(),
                revisionId,
                line.segmentId,
                line.line,
                line.source.name,
                line.startOffset,
                line.endOffset,
                line.renderedTextHash,
                runId,
                now,
                now,
            )
        }
    }

    private fun insertOutbox(noteId: String, runId: String, candidateId: String, revisionNo: Long) {
        val eventId = id()
        jdbcTemplate.update(
            """INSERT INTO context_outbox_events
                (id, note_id, run_id, type, payload, occurred_at)
               VALUES (?, ?, ?, 'CONTEXT_CANDIDATE_CHANGED', ?, ?)""",
            eventId,
            noteId,
            runId,
            """{"eventId":"$eventId","candidateId":"$candidateId","revisionNo":$revisionNo}""",
            now(),
        )
    }

    private fun line(lines: Map<Int, RenderedContextLine>, line: Int): RenderedContextLine =
        lines[line] ?: throw ContextApplyInvalidException()

    private fun validateContent(content: String) {
        val normalized = normalizeContent(content)
        if (normalized.isEmpty() || normalized.codePointCount(0, normalized.length) > 500) {
            throw ContextApplyInvalidException()
        }
    }

    private fun normalizeContent(content: String) = Normalizer.normalize(content.trim(), Normalizer.Form.NFC)

    private fun id(): String = TSID.Factory.getTsid().toString()

    private fun now(): OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC)

    private data class CandidateRow(val noteId: String, val revisionNo: Long, val status: String, val content: String)
}
