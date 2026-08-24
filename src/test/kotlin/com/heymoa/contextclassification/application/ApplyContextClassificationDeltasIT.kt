package com.heymoa.contextclassification.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.contextclassification.application.dto.AmendDelta
import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.application.dto.ClassificationDelta
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.ContextShortlistChannel
import com.heymoa.contextclassification.application.dto.CorrectDelta
import com.heymoa.contextclassification.application.dto.CreateDelta
import com.heymoa.contextclassification.application.dto.DroppedContextDelta
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.application.dto.ResolveDelta
import com.heymoa.contextclassification.application.dto.ResolveResult
import com.heymoa.contextclassification.application.dto.RetractDelta
import com.heymoa.contextclassification.application.dto.ShortlistedContextCandidate
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.security.MessageDigest
import java.time.Instant

class ApplyContextClassificationDeltasIT(
    private val applyService: ApplyContextClassificationRunService,
    private val snapshotService: GetContextClassificationSnapshotService,
    private val fixtures: Fixtures,
    private val sessionRepository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `CREATE AMEND CORRECT RETRACT는 revision과 provenance를 순서대로 남긴다`() {
        val source = source()
        val created = apply(
            source,
            "create-run",
            CreateDelta(0, ContextCandidateKind.DECISION, "초안", evidence(), emptyList()),
        )
        val candidateId = created.candidateIds.single()
        assertThat(
            jdbcTemplate.queryForMap(
                """SELECT line_no, line_source, start_offset, end_offset, rendered_text_hash
                     FROM context_candidate_evidence WHERE run_id =
                     (SELECT id FROM context_classification_runs WHERE run_key = 'create-run')""",
            ),
        ).containsAllEntriesOf(
            mapOf(
                "line_no" to 1,
                "line_source" to "BATCH",
                "start_offset" to 0,
                "end_offset" to 5,
                "rendered_text_hash" to sha("결정합니다"),
            ),
        )

        apply(
            source,
            "amend-run",
            AmendDelta(0, candidateId, 1, "보강", evidence(), emptyList()),
        )
        apply(
            source,
            "correct-run",
            CorrectDelta(
                0,
                candidateId,
                2,
                "정정",
                listOf(
                    ContextEvidence(ContextEvidenceRole.SUPPORTS, 1),
                    ContextEvidence(ContextEvidenceRole.REFUTES, 1),
                ),
                emptyList(),
            ),
        )
        val retracted = apply(
            source,
            "retract-run",
            RetractDelta(0, candidateId, 3, listOf(ContextEvidence(ContextEvidenceRole.RETRACTS, 1)), emptyList()),
        )

        assertThat(retracted.status).isEqualTo(ContextClassificationRunStatus.APPLIED)
        assertThat(long("SELECT current_revision_no FROM context_candidates WHERE id = ?", candidateId)).isEqualTo(4)
        assertThat(string("SELECT status FROM context_candidates WHERE id = ?", candidateId)).isEqualTo("CLOSED")
        assertThat(
            long("SELECT COUNT(*) FROM context_candidate_revisions WHERE candidate_id = ?", candidateId),
        ).isEqualTo(4)
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT operation FROM context_candidate_revisions WHERE candidate_id = ? ORDER BY revision_no",
                String::class.java,
                candidateId,
            ),
        ).containsExactly("CREATE", "AMEND", "CORRECT", "RETRACT")
        assertThat(
            long(
                "SELECT COUNT(*) FROM context_candidate_evidence e JOIN context_candidate_revisions r ON r.id = e.candidate_revision_id WHERE r.candidate_id = ?",
                candidateId,
            ),
        ).isEqualTo(5)
        assertThat(long("SELECT COUNT(*) FROM context_outbox_events WHERE note_id = ?", source.noteId)).isEqualTo(4)
        assertThat(
            long("SELECT COUNT(*) FROM context_classification_batch_outbox_events WHERE note_id = ?", source.noteId),
        ).isEqualTo(4)
    }

    @Test
    fun `AMEND는 NFC exact content의 앞뒤 공백을 의미 변경으로 보존한다`() {
        val source = source()
        val candidateId = apply(
            source,
            "create-exact-content",
            CreateDelta(0, ContextCandidateKind.DECISION, "결정", evidence(), emptyList()),
        ).candidateIds.single()

        val amended = apply(
            source,
            "amend-exact-content",
            AmendDelta(0, candidateId, 1, " 결정\n", evidence(), emptyList()),
        )

        assertThat(amended.status).isEqualTo(ContextClassificationRunStatus.APPLIED)
        assertThat(long("SELECT current_revision_no FROM context_candidates WHERE id = ?", candidateId)).isEqualTo(2)
        assertThat(
            string(
                "SELECT content FROM context_candidate_revisions WHERE candidate_id = ? AND revision_no = 2",
                candidateId,
            ),
        ).isEqualTo(" 결정\n")
    }

    @Test
    fun `RESOLVE는 질문을 닫고 결과 후보와 관계를 한 번에 만든다`() {
        val source = source()
        val questionId = apply(
            source,
            "question-run",
            CreateDelta(0, ContextCandidateKind.QUESTION, "언제 배포합니까", evidence(), emptyList()),
        ).candidateIds.single()

        val result = apply(
            source,
            "resolve-run",
            ResolveDelta(
                outputOrdinal = 0,
                targetCandidateId = questionId,
                expectedTargetRevision = 1,
                results = listOf(
                    ResolveResult(0, ContextCandidateKind.DECISION, "금요일 배포", evidence(), emptyList()),
                ),
            ),
        )

        assertThat(result.candidateIds).hasSize(2)
        val resultId = result.candidateIds.single { it != questionId }
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT status, close_reason FROM context_candidates WHERE id = ?",
                questionId,
            ),
        ).containsAllEntriesOf(mapOf("status" to "CLOSED", "close_reason" to "RESOLVED"))
        assertThat(
            jdbcTemplate.queryForMap(
                """SELECT operation, kind, status, close_reason, origin, actor_type, actor_id,
                          source_run_key, note_id, created_sequence, last_evidence_sequence,
                          ai_semantic_revision_count
                     FROM context_candidate_revisions
                    WHERE candidate_id = ? AND revision_no = 1""",
                resultId,
            ),
        ).containsAllEntriesOf(
            mapOf(
                "operation" to "RESOLVE",
                "status" to "OPEN",
                "origin" to "AI_CLASSIFIER",
                "actor_type" to "AI",
                "source_run_key" to "resolve-run",
                "note_id" to source.noteId,
                "created_sequence" to 1L,
                "last_evidence_sequence" to 1L,
                "ai_semantic_revision_count" to 0,
            ),
        )
        assertThat(
            long("SELECT COUNT(*) FROM context_resolutions WHERE question_candidate_id = ?", questionId),
        ).isEqualTo(1)
        assertThat(long("SELECT COUNT(*) FROM context_resolution_results")).isEqualTo(1)
        assertThat(
            long(
                """SELECT COUNT(*) FROM context_operation_revision_links l
                     JOIN context_candidate_revisions r
                       ON r.candidate_id = l.candidate_id AND r.revision_no = l.candidate_revision
                    WHERE l.run_id = (SELECT id FROM context_classification_runs WHERE run_key = 'resolve-run')
                      AND r.candidate_id = ?""",
                questionId,
            ),
        ).isEqualTo(2)
        assertThat(
            long(
                """SELECT COUNT(*) FROM context_operation_revision_links l
                     WHERE l.candidate_id = ?""",
                resultId,
            ),
        ).isZero()
        assertThat(long("SELECT COUNT(*) FROM context_outbox_events WHERE note_id = ?", source.noteId)).isEqualTo(2)
        assertThat(
            long("SELECT COUNT(*) FROM context_classification_batch_outbox_events WHERE note_id = ?", source.noteId),
        ).isEqualTo(2)
        val payload = string(
            "SELECT payload FROM context_outbox_events WHERE note_id = ? ORDER BY occurred_at DESC LIMIT 1",
            source.noteId,
        )
        val payloadJson = ObjectMapper().readTree(payload)
        assertThat(payloadJson.fieldNames().asSequence().toList()).containsExactly(
            "outboxEventId",
            "operationEvent",
            "workspaceId",
            "projectId",
            "noteId",
            "operation",
            "fromRevision",
            "toRevision",
            "resolution",
            "evidenceLinks",
            "contextAnchorLinks",
            "appliedAt",
        )
        assertThat(payloadJson["workspaceId"].textValue())
            .isEqualTo(payloadJson["toRevision"]["workspaceId"].textValue())
        assertThat(payloadJson["projectId"].textValue())
            .isEqualTo(payloadJson["toRevision"]["projectId"].textValue())
        assertThat(payloadJson["noteId"].textValue()).isEqualTo(source.noteId)
        assertThat(payloadJson["operation"].textValue()).isEqualTo("RESOLVE")
        assertThat(payloadJson["fromRevision"]).isNotNull()
        assertThat(payloadJson["toRevision"]).isNotNull()
        assertThat(payloadJson["resolution"]).isNotNull()
    }

    @Test
    fun `empty all-drop partial 결과와 drop 감사를 구분한다`() {
        val source = source()

        val empty = apply(source, "empty-run", emptyList(), emptyList(), false)
        val rejected = apply(
            source,
            "all-drop-run",
            emptyList(),
            listOf(DroppedContextDelta(0, "SCHEMA_INVALID")),
            true,
        )
        val partial = apply(
            source,
            "partial-run",
            listOf(CreateDelta(0, ContextCandidateKind.DECISION, "부분 적용", evidence(), emptyList())),
            listOf(DroppedContextDelta(1, "UNKNOWN_LINE")),
            true,
        )

        assertThat(empty.status).isEqualTo(ContextClassificationRunStatus.APPLIED)
        assertThat(rejected.status).isEqualTo(ContextClassificationRunStatus.REJECTED_OUTPUT)
        assertThat(partial.status).isEqualTo(ContextClassificationRunStatus.PARTIAL_RECORDED)
        assertThat(long("SELECT COUNT(*) FROM context_run_drops")).isEqualTo(2)
        assertThat(partial.appliedCount).isEqualTo(1)
        assertThat(partial.dropCount).isEqualTo(1)
        assertThat(
            long("SELECT COUNT(*) FROM context_classification_batch_outbox_events WHERE note_id = ?", source.noteId),
        ).isEqualTo(2)
        assertThat(
            long(
                """SELECT COUNT(*) FROM context_classification_batch_outbox_events b
                     JOIN context_classification_runs r ON r.id = b.run_id
                    WHERE r.run_key = 'all-drop-run'""",
            ),
        ).isZero()
        assertThat(
            jdbcTemplate.queryForMap(
                """SELECT from_sequence, to_sequence, raw_delta_saturated, semantic_unit_saturated
                     FROM context_classification_runs WHERE run_key = 'empty-run'""",
            ),
        ).containsAllEntriesOf(
            mapOf(
                "from_sequence" to 1L,
                "to_sequence" to 1L,
                "raw_delta_saturated" to false,
                "semantic_unit_saturated" to false,
            ),
        )
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT from_sequence, to_sequence FROM context_classification_runs WHERE run_key = 'all-drop-run'",
            ).values,
        ).containsOnlyNulls()
    }

    @Test
    fun `64자 runKey도 operation composite key와 revision snapshot에 안전하게 저장한다`() {
        val source = source()

        val result = apply(
            source,
            "r".repeat(64),
            CreateDelta(0, ContextCandidateKind.DECISION, "최대 run key", evidence(), emptyList()),
        )

        assertThat(result.status).isEqualTo(ContextClassificationRunStatus.APPLIED)
        assertThat(
            string(
                "SELECT source_run_key FROM context_candidate_revisions WHERE candidate_id = ?",
                result.candidateIds.single(),
            ),
        ).hasSize(64)
        assertThat(
            long(
                """SELECT COUNT(*) FROM context_operation_events e
                     JOIN context_classification_runs r ON r.id = e.run_id
                    WHERE r.run_key = ? AND e.output_ordinal = 0""",
                "r".repeat(64),
            ),
        ).isEqualTo(1)
    }

    private fun source(): Source {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val session = TranscriptionSession.create(noteId, Instant.now().plusSeconds(60))
        session.activate(Instant.now(), 0, 16_000, 1)
        val savedSession = sessionRepository.save(session)
        val segment = segmentRepository.save(
            TranscriptSegment.create(requireNotNull(savedSession.id), noteId, 1, "결정합니다", 0, 100),
        )
        return Source(noteId, requireNotNull(segment.id))
    }

    private fun apply(source: Source, runKey: String, delta: ClassificationDelta): ContextClassificationRunResult =
        apply(source, runKey, listOf(delta), emptyList(), false)

    private fun apply(
        source: Source,
        runKey: String,
        deltas: List<ClassificationDelta>,
        drops: List<DroppedContextDelta>,
        partialInvalid: Boolean,
    ): ContextClassificationRunResult {
        val snapshot = snapshotService(source.noteId, 0, 1, null)
        return applyService(
            ApplyContextClassificationCommand(
                noteId = source.noteId,
                runKey = runKey,
                payloadHash = runKey.padEnd(64, '0'),
                snapshotKey = snapshot.snapshotKey,
                fromSequence = 1,
                toSequence = 1,
                renderedLineMap = listOf(
                    RenderedContextLine(1, ContextLineSource.BATCH, source.segmentId, 1, 0, 5, sha("결정합니다")),
                ),
                deltas = deltas,
                drops = drops,
                partialInvalid = partialInvalid,
                shortlist = snapshot.material.candidateHeads.map {
                    ShortlistedContextCandidate(it.ordinal, it.candidateId, ContextShortlistChannel.RECENT)
                },
            ),
        )
    }

    private fun evidence() = listOf(ContextEvidence(ContextEvidenceRole.SUPPORTS, 1))

    private fun sha(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun long(sql: String, vararg args: Any): Long =
        requireNotNull(jdbcTemplate.queryForObject(sql, Long::class.java, *args))

    private fun string(sql: String, vararg args: Any): String =
        requireNotNull(jdbcTemplate.queryForObject(sql, String::class.java, *args))

    data class Source(val noteId: String, val segmentId: String)
}
