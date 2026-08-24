package com.heymoa.contextclassification.application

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
        assertThat(string("SELECT status FROM context_candidates WHERE id = ?", questionId)).isEqualTo("RESOLVED")
        assertThat(
            long("SELECT COUNT(*) FROM context_resolutions WHERE question_candidate_id = ?", questionId),
        ).isEqualTo(1)
        assertThat(long("SELECT COUNT(*) FROM context_resolution_results")).isEqualTo(1)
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
    }

    @Test
    fun `64자 runKey도 operation id에 안전하게 저장한다`() {
        val source = source()

        val result = apply(
            source,
            "r".repeat(64),
            CreateDelta(0, ContextCandidateKind.DECISION, "최대 run key", evidence(), emptyList()),
        )

        assertThat(result.status).isEqualTo(ContextClassificationRunStatus.APPLIED)
        assertThat(
            string(
                "SELECT operation_id FROM context_candidate_revisions WHERE candidate_id = ?",
                result.candidateIds.single(),
            ),
        ).hasSize(66)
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
