package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.ContextOperationFeedQueryDao
import com.heymoa.contextclassification.application.dto.ContextCandidateDeliveryEvidence
import com.heymoa.contextclassification.application.dto.ContextCandidateOperationProjection
import com.heymoa.contextclassification.application.dto.ContextOperationCursor
import com.heymoa.contextclassification.application.dto.ContextOperationRevisionProjection
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.contextclassification.domain.ContextOperationType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.ResultSetExtractor
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

@Repository
class ContextOperationFeedQueryDaoImpl(private val jdbcTemplate: JdbcTemplate) : ContextOperationFeedQueryDao {
    override fun findOperationsAfter(
        noteId: String,
        after: ContextOperationCursor?,
        limit: Int,
    ): List<ContextCandidateOperationProjection> {
        val operations = if (after == null) {
            jdbcTemplate.query(FIRST_PAGE_SQL, OPERATION_ROW, noteId, limit)
        } else {
            jdbcTemplate.query(
                NEXT_PAGE_SQL,
                OPERATION_ROW,
                noteId,
                after.createdAt.atOffset(ZoneOffset.UTC),
                after.runId,
                after.outputOrdinal,
                limit,
            )
        }
        if (operations.isEmpty()) return emptyList()

        val revisions = revisions(operations)
        val addedEvidence = addedEvidence(operations.filter { it.operation == ContextOperationType.REAFFIRM })
        return operations.map { operation ->
            val key = operation.runId to operation.outputOrdinal
            val operationRevisions = revisions[key].orEmpty()
            val operationEvidence = addedEvidence[key].orEmpty()
            ContextCandidateOperationProjection(
                cursor = ContextOperationCursor(operation.createdAt, operation.runId, operation.outputOrdinal),
                operation = operation.operation,
                candidateId = operation.questionCandidateId
                    ?: operationEvidence.firstOrNull()?.candidateId
                    ?: operationRevisions.first().candidateId,
                revisions = operationRevisions,
                addedEvidenceRevision = operationEvidence.firstOrNull()?.revisionNo,
                addedEvidence = operationEvidence.map { it.evidence },
            )
        }
    }

    private fun revisions(
        operations: List<OperationRow>,
    ): Map<Pair<String, Int>, List<ContextOperationRevisionProjection>> {
        val creating = operations.filter { it.operation != ContextOperationType.REAFFIRM }
        if (creating.isEmpty()) return emptyMap()
        val result = jdbcTemplate.query(
            REVISIONS_SQL.replace(":pairs", pairPlaceholders(creating.size)),
            ResultSetExtractor { rs ->
                val builders = linkedMapOf<Pair<String, Int>, MutableList<RevisionBuilder>>()
                while (rs.next()) {
                    val key = rs.getString("run_id") to rs.getInt("output_ordinal")
                    val operationBuilders = builders.getOrPut(key) { mutableListOf() }
                    val candidateId = rs.getString("candidate_id")
                    val revisionNo = rs.getLong("revision_no")
                    val builder = operationBuilders
                        .firstOrNull { it.candidateId == candidateId && it.revision == revisionNo }
                        ?: RevisionBuilder(
                            candidateId = candidateId,
                            revision = revisionNo,
                            kind = ContextCandidateKind.valueOf(rs.getString("kind")),
                            status = ContextCandidateStatus.valueOf(rs.getString("status")),
                            closeReason = rs.getString("close_reason")?.let(ContextCandidateCloseReason::valueOf),
                            content = rs.getString("content"),
                            createdSequence = rs.getLong("created_sequence"),
                        ).also(operationBuilders::add)
                    rs.getString("segment_id")?.let { segmentId ->
                        builder.evidence += ContextCandidateDeliveryEvidence(
                            segmentId = segmentId,
                            sequence = rs.getLong("evidence_sequence"),
                            role = ContextEvidenceRole.valueOf(rs.getString("evidence_role")),
                        )
                    }
                }
                builders
            },
            *creating.flatMap { listOf<Any>(it.runId, it.outputOrdinal) }.toTypedArray(),
        ) ?: return emptyMap()
        return result.mapValues { (_, builders) -> builders.map(RevisionBuilder::build) }
    }

    private fun addedEvidence(reaffirms: List<OperationRow>): Map<Pair<String, Int>, List<AddedEvidenceRow>> {
        if (reaffirms.isEmpty()) return emptyMap()
        return jdbcTemplate.query(
            ADDED_EVIDENCE_SQL.replace(":pairs", pairPlaceholders(reaffirms.size)),
            { rs, _ ->
                Pair(
                    rs.getString("run_id") to rs.getInt("output_ordinal"),
                    AddedEvidenceRow(
                        candidateId = rs.getString("candidate_id"),
                        revisionNo = rs.getLong("revision_no"),
                        evidence = ContextCandidateDeliveryEvidence(
                            segmentId = rs.getString("segment_id"),
                            sequence = rs.getLong("evidence_sequence"),
                            role = ContextEvidenceRole.valueOf(rs.getString("evidence_role")),
                        ),
                    ),
                )
            },
            *reaffirms.flatMap { listOf<Any>(it.runId, it.outputOrdinal) }.toTypedArray(),
        ).groupBy({ it.first }, { it.second })
    }

    private fun pairPlaceholders(count: Int) = (1..count).joinToString(", ") { "(?, ?)" }

    private data class OperationRow(
        val runId: String,
        val outputOrdinal: Int,
        val operation: ContextOperationType,
        val createdAt: Instant,
        val questionCandidateId: String?,
    )

    private data class AddedEvidenceRow(
        val candidateId: String,
        val revisionNo: Long,
        val evidence: ContextCandidateDeliveryEvidence,
    )

    private data class RevisionBuilder(
        val candidateId: String,
        val revision: Long,
        val kind: ContextCandidateKind,
        val status: ContextCandidateStatus,
        val closeReason: ContextCandidateCloseReason?,
        val content: String,
        val createdSequence: Long,
        val evidence: MutableList<ContextCandidateDeliveryEvidence> = mutableListOf(),
    ) {
        fun build() = ContextOperationRevisionProjection(
            candidateId = candidateId,
            revision = revision,
            kind = kind,
            status = status,
            closeReason = closeReason,
            content = content,
            createdSequence = createdSequence,
            evidence = evidence,
        )
    }

    companion object {
        private val OPERATION_ROW = { rs: ResultSet, _: Int ->
            OperationRow(
                runId = rs.getString("run_id"),
                outputOrdinal = rs.getInt("output_ordinal"),
                operation = ContextOperationType.valueOf(rs.getString("operation")),
                createdAt = requireNotNull(rs.getObject("created_at", OffsetDateTime::class.java)).toInstant(),
                questionCandidateId = rs.getString("question_candidate_id"),
            )
        }

        // revision 도 추가 근거도 없는 operation(중복 REAFFIRM 재전송)은 색인에 실을 것이
        // 없어 거른다. 걸러진 행은 커서를 전진시키지 않지만, 행이 불변이라 다시 훑어도
        // 같은 결과가 나온다.
        private const val MATERIAL_FILTER = """
               AND (EXISTS (SELECT 1 FROM context_candidate_revisions r
                             WHERE r.run_id = e.run_id AND r.output_ordinal = e.output_ordinal)
                 OR EXISTS (SELECT 1 FROM context_candidate_evidence ev
                             WHERE ev.run_id = e.run_id AND ev.output_ordinal = e.output_ordinal))
        """

        private const val PAGE_SELECT = """
            SELECT e.run_id, e.output_ordinal, e.operation, e.created_at, res.question_candidate_id
              FROM context_operation_events e
              LEFT JOIN context_resolutions res
                ON res.run_id = e.run_id AND res.output_ordinal = e.output_ordinal
        """

        private const val PAGE_ORDER = """
             ORDER BY e.created_at, e.run_id, e.output_ordinal
             LIMIT ?
        """

        private const val FIRST_PAGE_SQL = """
            $PAGE_SELECT
             WHERE e.note_id = ?
               $MATERIAL_FILTER
            $PAGE_ORDER
        """

        private const val NEXT_PAGE_SQL = """
            $PAGE_SELECT
             WHERE e.note_id = ?
               AND (e.created_at, e.run_id, e.output_ordinal) > (?, ?, ?)
               $MATERIAL_FILTER
            $PAGE_ORDER
        """

        // revision 의 evidence 는 그 operation 이 붙인 것만 조인한다 (e.run_id, e.output_ordinal
        // 일치). 이후 REAFFIRM 이 같은 revision 에 더한 근거가 섞이면 같은 커서가 읽는 시점에
        // 따라 다른 내용을 내서 replay 안전성이 깨진다.
        private const val REVISIONS_SQL = """
            SELECT r.run_id, r.output_ordinal, r.candidate_id, r.revision_no, r.kind, r.status,
                   r.close_reason, r.content, r.created_sequence,
                   e.segment_id, s.sequence AS evidence_sequence, e.evidence_role
              FROM context_candidate_revisions r
              LEFT JOIN context_resolutions res
                ON res.run_id = r.run_id AND res.output_ordinal = r.output_ordinal
              LEFT JOIN context_resolution_results rr
                ON rr.resolution_id = res.id
               AND rr.result_candidate_id = r.candidate_id
               AND rr.created_revision_no = r.revision_no
              LEFT JOIN context_candidate_evidence e
                ON e.candidate_revision_id = r.id
               AND e.run_id = r.run_id AND e.output_ordinal = r.output_ordinal
              LEFT JOIN transcript_segments s ON s.id = e.segment_id
             WHERE (r.run_id, r.output_ordinal) IN (:pairs)
             ORDER BY r.run_id, r.output_ordinal, COALESCE(rr.result_ordinal, -1), r.candidate_id,
                      s.sequence, e.segment_id, e.evidence_role
        """

        private const val ADDED_EVIDENCE_SQL = """
            SELECT e.run_id, e.output_ordinal, r.candidate_id, r.revision_no, e.segment_id,
                   s.sequence AS evidence_sequence, e.evidence_role
              FROM context_candidate_evidence e
              JOIN context_candidate_revisions r ON r.id = e.candidate_revision_id
              JOIN transcript_segments s ON s.id = e.segment_id
             WHERE (e.run_id, e.output_ordinal) IN (:pairs)
             ORDER BY e.run_id, e.output_ordinal, s.sequence, e.segment_id, e.evidence_role
        """
    }
}
