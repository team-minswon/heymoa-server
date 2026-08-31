package com.heymoa.contextclassification.infra.persistence

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.contextclassification.application.ContextApplyInvalidException
import com.heymoa.contextclassification.application.ContextApplyRejectReason
import com.heymoa.contextclassification.application.ContextCandidateContentValidator
import com.heymoa.contextclassification.application.ContextClassificationStore
import com.heymoa.contextclassification.application.ContextSnapshotStaleException
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import io.hypersistence.tsid.TSID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

@Repository
class JdbcContextClassificationStore(
    private val jdbcTemplate: JdbcTemplate,
    private val contentValidator: ContextCandidateContentValidator,
    private val objectMapper: ObjectMapper,
) : ContextClassificationStore {
    override fun createCandidate(
        noteId: String,
        runId: String,
        outputOrdinal: Int,
        operation: String,
        kind: ContextCandidateKind,
        content: String,
        evidence: List<ContextEvidence>,
        anchors: List<Int>,
        lines: Map<Int, RenderedContextLine>,
    ): String {
        val normalizedContent = contentValidator(content)
        ensureOperation(runId, outputOrdinal, operation)
        val candidateId = id()
        val createdSequence = evidence.filter { it.role.name == "SUPPORTS" }
            .minOfOrNull { line(lines, it.line).sequence }
            ?: throw ContextApplyInvalidException(ContextApplyRejectReason.STORE_SUPPORTS_EVIDENCE_MISSING)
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
        val revisionId = insertRevision(
            candidateId = candidateId,
            revisionNo = 1,
            kind = kind.name,
            status = "OPEN",
            closeReason = null,
            content = normalizedContent,
            runId = runId,
            outputOrdinal = outputOrdinal,
            createdSequence = createdSequence,
            lastEvidenceSequence = evidenceSequence,
            aiSemanticRevisionCount = 0,
        )
        if (operation != "RESOLVE") {
            insertRevisionLink(runId, outputOrdinal, candidateId, 1, "TO")
        }
        insertProvenance(revisionId, runId, outputOrdinal, evidence, anchors, lines)
        return candidateId
    }

    override fun reviseCandidate(
        runId: String,
        outputOrdinal: Int,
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
            """SELECT c.note_id, c.kind, c.current_revision_no, c.status, c.close_reason,
                      c.created_sequence, c.last_evidence_sequence, c.ai_semantic_revision_count, r.content
                 FROM context_candidates c
                 JOIN context_candidate_revisions r
                   ON r.candidate_id = c.id AND r.revision_no = c.current_revision_no
                WHERE c.id = ? FOR UPDATE""",
            { rs, _ ->
                CandidateRow(
                    noteId = rs.getString("note_id"),
                    kind = rs.getString("kind"),
                    revisionNo = rs.getLong("current_revision_no"),
                    status = rs.getString("status"),
                    closeReason = rs.getString("close_reason"),
                    createdSequence = rs.getLong("created_sequence"),
                    lastEvidenceSequence = rs.getLong("last_evidence_sequence"),
                    aiSemanticRevisionCount = rs.getInt("ai_semantic_revision_count"),
                    content = rs.getString("content"),
                )
            },
            candidateId,
        ).firstOrNull() ?: throw ContextApplyInvalidException(ContextApplyRejectReason.STORE_TARGET_MISSING)
        if (candidate.revisionNo != expectedRevision || candidate.status != "OPEN") {
            throw ContextSnapshotStaleException()
        }
        ensureOperation(runId, outputOrdinal, operation)
        insertRevisionLink(runId, outputOrdinal, candidateId, expectedRevision, "FROM")
        val nextRevision = expectedRevision + 1
        val nextContent = contentValidator(content ?: candidate.content)
        val evidenceSequence = evidence.maxOfOrNull { line(lines, it.line).sequence }
        val nextStatus = closeStatus ?: "OPEN"
        val nextLastEvidenceSequence = maxOf(candidate.lastEvidenceSequence, evidenceSequence ?: 0)
        val nextAiSemanticRevisionCount = candidate.aiSemanticRevisionCount + 1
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
        val revisionId = insertRevision(
            candidateId = candidateId,
            revisionNo = nextRevision,
            kind = candidate.kind,
            status = nextStatus,
            closeReason = closeReason,
            content = nextContent,
            runId = runId,
            outputOrdinal = outputOrdinal,
            createdSequence = candidate.createdSequence,
            lastEvidenceSequence = nextLastEvidenceSequence,
            aiSemanticRevisionCount = nextAiSemanticRevisionCount,
        )
        insertRevisionLink(runId, outputOrdinal, candidateId, nextRevision, "TO")
        insertProvenance(revisionId, runId, outputOrdinal, evidence, anchors, lines)
    }

    override fun createResolution(
        runId: String,
        outputOrdinal: Int,
        questionCandidateId: String,
        closedQuestionRevisionNo: Long,
        resultCandidateIds: List<Pair<Int, String>>,
    ) {
        val resolutionId = id()
        val now = now()
        jdbcTemplate.update(
            """INSERT INTO context_resolutions
                (id, run_id, output_ordinal, question_candidate_id, closed_question_revision_no, created_at, updated_at)
               VALUES (?, ?, ?, ?, ?, ?, ?)""",
            resolutionId,
            runId,
            outputOrdinal,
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
        outputOrdinal: Int,
        candidateId: String,
        expectedRevision: Long,
        evidence: List<ContextEvidence>,
        anchors: List<Int>,
        lines: Map<Int, RenderedContextLine>,
    ) {
        ensureOperation(runId, outputOrdinal, "REAFFIRM")
        val candidate = jdbcTemplate.query(
            """SELECT c.current_revision_no, c.status, r.id
                 FROM context_candidates c
                 JOIN context_candidate_revisions r
                   ON r.candidate_id = c.id AND r.revision_no = c.current_revision_no
                WHERE c.id = ? FOR UPDATE""",
            { rs, _ -> Triple(rs.getLong(1), rs.getString(2), rs.getString(3)) },
            candidateId,
        ).firstOrNull() ?: throw ContextApplyInvalidException(ContextApplyRejectReason.STORE_REAFFIRM_TARGET_MISSING)
        if (candidate.first != expectedRevision || candidate.second != "OPEN") {
            throw ContextSnapshotStaleException()
        }

        var lastInsertedSequence: Long? = null
        evidence.forEach { evidenceItem ->
            val line = evidenceLine(lines, evidenceItem)
            val inserted = jdbcTemplate.update(
                """INSERT INTO context_candidate_evidence
                    (id, candidate_revision_id, segment_id, evidence_role, line_no, line_source,
                     start_offset, end_offset, rendered_text_hash, run_id, output_ordinal, created_at, updated_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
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
                outputOrdinal,
                now(),
                now(),
            )
            if (inserted == 1) lastInsertedSequence = maxOf(lastInsertedSequence ?: 0, line.sequence)
        }
        anchors.forEach { lineNumber ->
            val line = anchorLine(lines, lineNumber)
            jdbcTemplate.update(
                """INSERT INTO context_candidate_anchors
                    (id, candidate_revision_id, segment_id, line_no, line_source, start_offset,
                     end_offset, rendered_text_hash, run_id, output_ordinal, created_at, updated_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                   ON CONFLICT (candidate_revision_id, segment_id) DO NOTHING""",
                id(),
                candidate.third,
                line.segmentId,
                line.line,
                line.source.name,
                line.startOffset,
                line.endOffset,
                line.renderedTextHash,
                runId,
                outputOrdinal,
                now(),
                now(),
            )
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

    override fun saveOperationOutbox(runId: String, outputOrdinal: Int, appliedAt: Instant) {
        val scope = scope(runId)
        val operation = operation(runId, outputOrdinal)
        val revisions = revisionSnapshots(runId, outputOrdinal)
        val toRevision = when (operation) {
            "RESOLVE" -> revisions.single { it["kind"] == "QUESTION" && it["status"] == "CLOSED" }
            else -> revisions.single()
        }
        val fromRevision = (toRevision["revision"] as Long).takeIf { it > 1 }
            ?.let { revisionSnapshot(toRevision["candidateId"] as String, it - 1) }
        val resolution = if (operation == "RESOLVE") {
            resolutionSnapshot(runId, outputOrdinal, toRevision, revisions)
        } else {
            null
        }
        val eventId = id()
        val payload = linkedMapOf<String, Any?>(
            "outboxEventId" to eventId,
            "operationEvent" to mapOf("runKey" to scope.runKey, "outputOrdinal" to outputOrdinal),
            "workspaceId" to scope.workspaceId,
            "projectId" to scope.projectId,
            "noteId" to scope.noteId,
            "operation" to operation,
            "fromRevision" to fromRevision,
            "toRevision" to toRevision,
            "resolution" to resolution,
            "evidenceLinks" to if (operation == "RESOLVE") emptyList<Any>() else evidenceLinks(toRevision),
            "contextAnchorLinks" to if (operation == "RESOLVE") emptyList<Any>() else anchorLinks(toRevision),
            "appliedAt" to appliedAt.toString(),
        )
        jdbcTemplate.update(
            """INSERT INTO context_outbox_events
                (id, note_id, run_id, output_ordinal, type, event_version, payload, occurred_at)
               VALUES (?, ?, ?, ?, 'CONTEXT_CANDIDATE_OPERATION_COMMITTED', 2, ?, ?)""",
            eventId,
            scope.noteId,
            runId,
            outputOrdinal,
            objectMapper.writeValueAsString(payload),
            appliedAt.atOffset(ZoneOffset.UTC),
        )
    }

    override fun saveSuccessfulRunRange(
        runId: String,
        fromSequence: Long,
        toSequence: Long,
        rawDeltaSaturated: Boolean,
        semanticUnitSaturated: Boolean,
    ) {
        jdbcTemplate.update(
            """UPDATE context_classification_runs
                  SET from_sequence = ?, to_sequence = ?, raw_delta_saturated = ?, semantic_unit_saturated = ?
                WHERE id = ?""",
            fromSequence,
            toSequence,
            rawDeltaSaturated,
            semanticUnitSaturated,
            runId,
        )
    }

    override fun saveBatchOutbox(
        runId: String,
        applyStatus: ContextClassificationRunStatus,
        fromSequence: Long,
        toSequence: Long,
        fromStartedAtMs: Long,
        toEndedAtMs: Long,
        rawDeltaSaturated: Boolean,
        semanticUnitSaturated: Boolean,
        appliedAt: Instant,
    ) {
        require(
            applyStatus == ContextClassificationRunStatus.APPLIED ||
                applyStatus == ContextClassificationRunStatus.PARTIAL_RECORDED,
        )
        val scope = scope(runId)
        val eventId = id()
        val payload = linkedMapOf<String, Any?>(
            "outboxEventId" to eventId,
            "runKey" to scope.runKey,
            "noteId" to scope.noteId,
            "applyStatus" to applyStatus.name,
            "fromSequence" to fromSequence,
            "toSequence" to toSequence,
            "fromStartedAtMs" to fromStartedAtMs,
            "toEndedAtMs" to toEndedAtMs,
            "rawDeltaSaturated" to rawDeltaSaturated,
            "semanticUnitSaturated" to semanticUnitSaturated,
            "appliedAt" to appliedAt.toString(),
        )
        jdbcTemplate.update(
            """INSERT INTO context_classification_batch_outbox_events
                (id, note_id, run_id, type, event_version, payload, occurred_at)
               VALUES (?, ?, ?, 'CONTEXT_CLASSIFICATION_BATCH_APPLIED', 1, ?, ?)""",
            eventId,
            scope.noteId,
            runId,
            objectMapper.writeValueAsString(payload),
            appliedAt.atOffset(ZoneOffset.UTC),
        )
    }

    private fun resolutionSnapshot(
        runId: String,
        outputOrdinal: Int,
        question: Map<String, Any?>,
        revisions: List<Map<String, Any?>>,
    ): Map<String, Any?> {
        val resolutionId = requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT id FROM context_resolutions WHERE run_id = ? AND output_ordinal = ?",
                String::class.java,
                runId,
                outputOrdinal,
            ),
        )
        val ordinalByCandidate = jdbcTemplate.query(
            "SELECT result_candidate_id, result_ordinal FROM context_resolution_results WHERE resolution_id = ?",
            { rs, _ -> rs.getString("result_candidate_id") to rs.getInt("result_ordinal") },
            resolutionId,
        ).toMap()
        val results = revisions.filter { it["candidateId"] != question["candidateId"] }
            .sortedBy { ordinalByCandidate.getValue(it["candidateId"] as String) }
            .map { revision ->
                mapOf(
                    "resultOrdinal" to ordinalByCandidate.getValue(revision["candidateId"] as String),
                    "revision" to revision,
                    "evidenceLinks" to evidenceLinks(revision),
                    "contextAnchorLinks" to anchorLinks(revision),
                )
            }
        return mapOf("resolutionId" to resolutionId, "question" to question, "results" to results)
    }

    private fun revisionSnapshots(runId: String, outputOrdinal: Int): List<Map<String, Any?>> = jdbcTemplate.query(
        """SELECT r.*, $RESOLVES_CANDIDATE_ID FROM context_candidate_revisions r
            $RESOLUTION_JOIN
            WHERE r.run_id = ? AND r.output_ordinal = ? ORDER BY r.candidate_id, r.revision_no""",
        { rs, _ -> revisionSnapshot(rs) },
        runId,
        outputOrdinal,
    )

    private fun revisionSnapshot(candidateId: String, revisionNo: Long): Map<String, Any?> = jdbcTemplate.query(
        """SELECT r.*, $RESOLVES_CANDIDATE_ID FROM context_candidate_revisions r
            $RESOLUTION_JOIN
            WHERE r.candidate_id = ? AND r.revision_no = ?""",
        { rs, _ -> revisionSnapshot(rs) },
        candidateId,
        revisionNo,
    ).single()

    private fun revisionSnapshot(rs: java.sql.ResultSet): Map<String, Any?> = linkedMapOf(
        "candidateId" to rs.getString("candidate_id"),
        "revision" to rs.getLong("revision_no"),
        "kind" to rs.getString("kind"),
        "status" to rs.getString("status"),
        "closeReason" to rs.getString("close_reason"),
        "content" to rs.getString("content"),
        "origin" to rs.getString("origin"),
        "actorType" to rs.getString("actor_type"),
        "actorId" to rs.getString("actor_id"),
        "sourceRunKey" to rs.getString("source_run_key"),
        "workspaceId" to rs.getString("workspace_id"),
        "projectId" to rs.getString("project_id"),
        "noteId" to rs.getString("note_id"),
        "createdSequence" to rs.getLong("created_sequence"),
        "lastEvidenceSequence" to rs.getLong("last_evidence_sequence"),
        "aiSemanticRevisionCount" to rs.getInt("ai_semantic_revision_count"),
        "revisionSource" to rs.getString("revision_source"),
        "resolvesCandidateId" to rs.getString("resolves_candidate_id"),
        "createdAt" to rs.getObject("created_at", OffsetDateTime::class.java).toInstant().toString(),
    )

    private fun evidenceLinks(revision: Map<String, Any?>): List<Map<String, Any?>> = jdbcTemplate.query(
        """SELECT e.id, e.segment_id, s.sequence, e.evidence_role, e.line_source, e.line_no,
                  e.start_offset, e.end_offset, e.rendered_text_hash
             FROM context_candidate_evidence e
             JOIN context_candidate_revisions r ON r.id = e.candidate_revision_id
             JOIN transcript_segments s ON s.id = e.segment_id
            WHERE r.candidate_id = ? AND r.revision_no = ?
            ORDER BY s.sequence, e.segment_id, e.evidence_role""",
        { rs, _ ->
            linkedMapOf(
                "evidenceLinkId" to rs.getString("id"),
                "candidateId" to revision["candidateId"],
                "candidateRevision" to revision["revision"],
                "segmentId" to rs.getString("segment_id"),
                "sequence" to rs.getLong("sequence"),
                "role" to rs.getString("evidence_role"),
                "source" to rs.getString("line_source"),
                "line" to rs.getInt("line_no"),
                "startOffset" to rs.getInt("start_offset"),
                "endOffset" to rs.getInt("end_offset"),
                "renderedTextHash" to rs.getString("rendered_text_hash"),
            )
        },
        revision["candidateId"],
        revision["revision"],
    )

    private fun anchorLinks(revision: Map<String, Any?>): List<Map<String, Any?>> = jdbcTemplate.query(
        """SELECT a.id, a.segment_id, s.sequence, a.line_source, a.line_no,
                  a.start_offset, a.end_offset, a.rendered_text_hash
             FROM context_candidate_anchors a
             JOIN context_candidate_revisions r ON r.id = a.candidate_revision_id
             JOIN transcript_segments s ON s.id = a.segment_id
            WHERE r.candidate_id = ? AND r.revision_no = ?
            ORDER BY s.sequence, a.segment_id""",
        { rs, _ ->
            linkedMapOf(
                "contextAnchorLinkId" to rs.getString("id"),
                "candidateId" to revision["candidateId"],
                "candidateRevision" to revision["revision"],
                "segmentId" to rs.getString("segment_id"),
                "sequence" to rs.getLong("sequence"),
                "source" to rs.getString("line_source"),
                "line" to rs.getInt("line_no"),
                "startOffset" to rs.getInt("start_offset"),
                "endOffset" to rs.getInt("end_offset"),
                "renderedTextHash" to rs.getString("rendered_text_hash"),
            )
        },
        revision["candidateId"],
        revision["revision"],
    )

    private fun insertRevision(
        candidateId: String,
        revisionNo: Long,
        kind: String,
        status: String,
        closeReason: String?,
        content: String,
        runId: String,
        outputOrdinal: Int,
        createdSequence: Long,
        lastEvidenceSequence: Long,
        aiSemanticRevisionCount: Int,
    ): String = id().also { revisionId ->
        val now = now()
        val scope = scope(runId)
        val operation = operation(runId, outputOrdinal)
        jdbcTemplate.update(
            """INSERT INTO context_candidate_revisions
                (id, candidate_id, revision_no, kind, status, close_reason, content,
                 origin, actor_type, actor_id, source_run_key, workspace_id, project_id, note_id,
                 created_sequence, last_evidence_sequence, ai_semantic_revision_count, revision_source,
                 run_id, output_ordinal, operation, created_at, updated_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, 'AI_CLASSIFIER', 'AI', NULL, ?, ?, ?, ?, ?, ?, ?, 'LIVE', ?, ?, ?, ?, ?)""",
            revisionId,
            candidateId,
            revisionNo,
            kind,
            status,
            closeReason,
            content,
            scope.runKey,
            scope.workspaceId,
            scope.projectId,
            scope.noteId,
            createdSequence,
            lastEvidenceSequence,
            aiSemanticRevisionCount,
            runId,
            outputOrdinal,
            operation,
            now,
            now,
        )
    }

    private fun ensureOperation(runId: String, outputOrdinal: Int, operation: String) {
        jdbcTemplate.update(
            """INSERT INTO context_operation_events (run_id, output_ordinal, operation, created_at, note_id)
               SELECT ?, ?, ?, ?, r.note_id FROM context_classification_runs r WHERE r.id = ?
               ON CONFLICT (run_id, output_ordinal) DO NOTHING""",
            runId,
            outputOrdinal,
            operation,
            now(),
            runId,
        )
        if (operation(runId, outputOrdinal) !=
            operation
        ) {
            throw ContextApplyInvalidException(ContextApplyRejectReason.STORE_OPERATION_TYPE_CONFLICT)
        }
    }

    private fun insertRevisionLink(
        runId: String,
        outputOrdinal: Int,
        candidateId: String,
        candidateRevision: Long,
        revisionRole: String,
    ) {
        jdbcTemplate.update(
            """INSERT INTO context_operation_revision_links
                (run_id, output_ordinal, candidate_id, candidate_revision, revision_role)
               VALUES (?, ?, ?, ?, ?)""",
            runId,
            outputOrdinal,
            candidateId,
            candidateRevision,
            revisionRole,
        )
    }

    private fun operation(runId: String, outputOrdinal: Int): String = requireNotNull(
        jdbcTemplate.queryForObject(
            "SELECT operation FROM context_operation_events WHERE run_id = ? AND output_ordinal = ?",
            String::class.java,
            runId,
            outputOrdinal,
        ),
    )

    private fun scope(runId: String): ScopeRow = jdbcTemplate.query(
        """SELECT r.run_key, r.note_id, n.project_id, p.workspace_id
             FROM context_classification_runs r
             JOIN notes n ON n.id = r.note_id
             JOIN projects p ON p.id = n.project_id
            WHERE r.id = ?""",
        { rs, _ ->
            ScopeRow(
                runKey = rs.getString("run_key"),
                noteId = rs.getString("note_id"),
                projectId = rs.getString("project_id"),
                workspaceId = rs.getString("workspace_id"),
            )
        },
        runId,
    ).single()

    private fun insertProvenance(
        revisionId: String,
        runId: String,
        outputOrdinal: Int,
        evidence: List<ContextEvidence>,
        anchors: List<Int>,
        lines: Map<Int, RenderedContextLine>,
    ) {
        val now = now()
        evidence.forEach { evidenceItem ->
            val line = evidenceLine(lines, evidenceItem)
            jdbcTemplate.update(
                """INSERT INTO context_candidate_evidence
                    (id, candidate_revision_id, segment_id, evidence_role, line_no, line_source,
                     start_offset, end_offset, rendered_text_hash, run_id, output_ordinal, created_at, updated_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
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
                outputOrdinal,
                now,
                now,
            )
        }
        anchors.forEach { lineNumber ->
            val line = anchorLine(lines, lineNumber)
            jdbcTemplate.update(
                """INSERT INTO context_candidate_anchors
                    (id, candidate_revision_id, segment_id, line_no, line_source, start_offset,
                     end_offset, rendered_text_hash, run_id, output_ordinal, created_at, updated_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                id(),
                revisionId,
                line.segmentId,
                line.line,
                line.source.name,
                line.startOffset,
                line.endOffset,
                line.renderedTextHash,
                runId,
                outputOrdinal,
                now,
                now,
            )
        }
    }

    private fun line(lines: Map<Int, RenderedContextLine>, line: Int): RenderedContextLine =
        lines[line] ?: throw ContextApplyInvalidException(ContextApplyRejectReason.STORE_LINE_UNKNOWN)

    /**
     * 근거 line 의 출처 규칙은 여기 한 곳에만 있다. REFERENCES 를 뺀 나머지 role 은 BATCH line 만
     * 근거로 삼는다 — 그래야 "이 revision 의 지지 근거는 이 run 이 실제로 분석한 배치에서 나왔다"가
     * 참이 된다. 옛 문맥을 가리키는 통로는 anchor(WINDOW 전용)다.
     */
    private fun evidenceLine(lines: Map<Int, RenderedContextLine>, item: ContextEvidence): RenderedContextLine {
        val line = line(lines, item.line)
        if (item.role.name != "REFERENCES" &&
            line.source.name != "BATCH"
        ) {
            throw ContextApplyInvalidException(ContextApplyRejectReason.STORE_EVIDENCE_SOURCE_MISMATCH)
        }
        return line
    }

    private fun anchorLine(lines: Map<Int, RenderedContextLine>, lineNumber: Int): RenderedContextLine {
        val line = line(lines, lineNumber)
        if (line.source.name !=
            "WINDOW"
        ) {
            throw ContextApplyInvalidException(ContextApplyRejectReason.STORE_ANCHOR_SOURCE_INVALID)
        }
        return line
    }

    private fun id(): String = TSID.Factory.getTsid().toString()

    private fun now(): OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC)

    private data class CandidateRow(
        val noteId: String,
        val kind: String,
        val revisionNo: Long,
        val status: String,
        val closeReason: String?,
        val createdSequence: Long,
        val lastEvidenceSequence: Long,
        val aiSemanticRevisionCount: Int,
        val content: String,
    )

    private data class ScopeRow(val runKey: String, val noteId: String, val projectId: String, val workspaceId: String)

    private companion object {
        // RESOLVE 결과로 태어난 후보는 이후 AMEND/CORRECT/RETRACT 에서도 원래 Question 을 가리킨다.
        // REST 조회(ContextCandidateViewerQueryDaoImpl)가 같은 유도식을 쓴다 — 둘이 갈라지면
        // 실시간으로 갱신한 뷰어와 새로고침한 뷰어가 다른 계보를 본다.
        const val RESOLVES_CANDIDATE_ID = "resolution.question_candidate_id AS resolves_candidate_id"
        const val RESOLUTION_JOIN = """
            LEFT JOIN context_resolution_results resolution_result
              ON resolution_result.result_candidate_id = r.candidate_id
            LEFT JOIN context_resolutions resolution ON resolution.id = resolution_result.resolution_id
        """
    }
}
