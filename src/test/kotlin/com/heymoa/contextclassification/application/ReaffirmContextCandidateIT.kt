package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.ContextShortlistChannel
import com.heymoa.contextclassification.application.dto.CreateDelta
import com.heymoa.contextclassification.application.dto.ReaffirmDelta
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.application.dto.ShortlistedContextCandidate
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.security.MessageDigest
import java.time.Instant

class ReaffirmContextCandidateIT(
    private val applyService: ApplyContextClassificationRunService,
    private val snapshotService: GetContextClassificationSnapshotService,
    private val fixtures: Fixtures,
    private val sessionRepository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `REAFFIRM은 현재 revision에 신규 evidence만 붙인다`() {
        val source = source()
        val candidateId = apply(
            source,
            TSID.Factory.getTsid().toString(),
            CreateDelta(0, ContextCandidateKind.DECISION, "금요일 배포", listOf(evidence(1)), emptyList()),
        ).candidateIds.single()

        val reaffirmRunKey = TSID.Factory.getTsid().toString()
        apply(
            source,
            reaffirmRunKey,
            ReaffirmDelta(0, candidateId, 1, listOf(evidence(2)), emptyList()),
        )

        assertThat(
            long("SELECT COUNT(*) FROM context_candidate_revisions WHERE candidate_id = ?", candidateId),
        ).isEqualTo(1)
        assertThat(
            long(
                "SELECT COUNT(*) FROM context_candidate_evidence e JOIN context_candidate_revisions r ON r.id = e.candidate_revision_id WHERE r.candidate_id = ?",
                candidateId,
            ),
        ).isEqualTo(2)
        assertThat(long("SELECT last_evidence_sequence FROM context_candidates WHERE id = ?", candidateId)).isEqualTo(2)
        // head 만 올리고 revision 행을 두면, 이후 AMEND/CORRECT 의 outbox 가 그 행을 읽어
        // 실제보다 작은 lastEvidenceSequence 를 발행한다.
        assertThat(
            long(
                """SELECT last_evidence_sequence FROM context_candidate_revisions
                     WHERE candidate_id = ? AND revision_no = 1""",
                candidateId,
            ),
        ).isEqualTo(2)
        assertThat(
            long("SELECT ai_semantic_revision_count FROM context_candidates WHERE id = ?", candidateId),
        ).isZero()
        assertThat(long("SELECT COUNT(*) FROM context_outbox_events WHERE note_id = ?", source.noteId)).isEqualTo(1)
        assertThat(
            long(
                """SELECT COUNT(*) FROM context_operation_events o
                     JOIN context_classification_runs r ON r.id = o.run_id
                    WHERE r.run_key = ? AND o.output_ordinal = 0 AND o.operation = 'REAFFIRM'""",
                reaffirmRunKey,
            ),
        ).isEqualTo(1)
        assertThat(
            long(
                """SELECT COUNT(*) FROM context_candidate_evidence e
                     JOIN context_classification_runs r ON r.id = e.run_id
                    WHERE r.run_key = ? AND e.output_ordinal = 0""",
                reaffirmRunKey,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `같은 REAFFIRM evidence 재전송은 완전한 no-op이다`() {
        val source = source()
        val candidateId = apply(
            source,
            TSID.Factory.getTsid().toString(),
            CreateDelta(0, ContextCandidateKind.DECISION, "금요일 배포", listOf(evidence(1)), emptyList()),
        ).candidateIds.single()
        apply(
            source,
            TSID.Factory.getTsid().toString(),
            ReaffirmDelta(0, candidateId, 1, listOf(evidence(2)), emptyList()),
        )

        apply(
            source,
            TSID.Factory.getTsid().toString(),
            ReaffirmDelta(0, candidateId, 1, listOf(evidence(2)), emptyList()),
        )

        assertThat(
            long(
                "SELECT COUNT(*) FROM context_candidate_evidence e JOIN context_candidate_revisions r ON r.id = e.candidate_revision_id WHERE r.candidate_id = ?",
                candidateId,
            ),
        ).isEqualTo(2)
        assertThat(long("SELECT current_revision_no FROM context_candidates WHERE id = ?", candidateId)).isEqualTo(1)
        assertThat(long("SELECT COUNT(*) FROM context_outbox_events WHERE note_id = ?", source.noteId)).isEqualTo(1)
    }

    @Test
    fun `REAFFIRM context anchor도 operation ordinal 계보를 남긴다`() {
        val source = source()
        val candidateId = apply(
            source,
            TSID.Factory.getTsid().toString(),
            CreateDelta(0, ContextCandidateKind.DECISION, "금요일 배포", listOf(evidence(1)), emptyList()),
        ).candidateIds.single()
        val snapshot = snapshotService(source.noteId, 1, 2, 1)

        applyService(
            ApplyContextClassificationCommand(
                noteId = source.noteId,
                runKey = "0J0000REAFFRM",
                payloadHash = "0J0000REAFFRM".padEnd(64, '0'),
                snapshotKey = snapshot.snapshotKey,
                fromSequence = 2,
                toSequence = 2,
                renderedLineMap = source.segmentIds.mapIndexed { index, id ->
                    val text = source.texts[index]
                    RenderedContextLine(
                        index + 1,
                        if (index == 0) ContextLineSource.WINDOW else ContextLineSource.BATCH,
                        id,
                        (index + 1).toLong(),
                        0,
                        text.length,
                        sha(text),
                    )
                },
                deltas = listOf(ReaffirmDelta(0, candidateId, 1, listOf(evidence(2)), listOf(1))),
                drops = emptyList(),
                partialInvalid = false,
                shortlist = snapshot.material.candidateHeads.map {
                    ShortlistedContextCandidate(it.ordinal, it.candidateId, ContextShortlistChannel.RECENT)
                },
            ),
        )

        assertThat(
            long(
                """SELECT COUNT(*) FROM context_candidate_anchors a
                     JOIN context_classification_runs r ON r.id = a.run_id
                    WHERE r.run_key = ? AND a.output_ordinal = 0""",
                "0J0000REAFFRM",
            ),
        ).isEqualTo(1)
    }

    private fun source(): Source {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val session = TranscriptionSession.create(noteId, Instant.now().plusSeconds(60))
        session.activate(Instant.now(), 0, 16_000, 1)
        val savedSession = sessionRepository.save(session)
        val first = segmentRepository.save(
            TranscriptSegment.create(requireNotNull(savedSession.id), noteId, 1, "배포합니다", 0, 100),
        )
        val second = segmentRepository.save(
            TranscriptSegment.create(requireNotNull(savedSession.id), noteId, 2, "금요일입니다", 101, 200),
        )
        return Source(
            noteId,
            listOf(requireNotNull(first.id), requireNotNull(second.id)),
            listOf("배포합니다", "금요일입니다"),
        )
    }

    private fun apply(
        source: Source,
        runKey: String,
        delta: com.heymoa.contextclassification.application.dto.ClassificationDelta,
    ): ContextClassificationRunResult {
        val snapshot = snapshotService(source.noteId, 0, 2, null)
        return applyService(
            ApplyContextClassificationCommand(
                noteId = source.noteId,
                runKey = runKey,
                payloadHash = runKey.padEnd(64, '0'),
                snapshotKey = snapshot.snapshotKey,
                fromSequence = 1,
                toSequence = 2,
                renderedLineMap = source.segmentIds.mapIndexed { index, id ->
                    val text = source.texts[index]
                    RenderedContextLine(
                        index + 1,
                        ContextLineSource.BATCH,
                        id,
                        (index + 1).toLong(),
                        0,
                        text.length,
                        sha(text),
                    )
                },
                deltas = listOf(delta),
                drops = emptyList(),
                partialInvalid = false,
                shortlist = snapshot.material.candidateHeads.map {
                    ShortlistedContextCandidate(it.ordinal, it.candidateId, ContextShortlistChannel.RECENT)
                },
            ),
        )
    }

    private fun evidence(line: Int) = ContextEvidence(ContextEvidenceRole.SUPPORTS, line)

    private fun sha(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun long(sql: String, vararg args: Any): Long =
        requireNotNull(jdbcTemplate.queryForObject(sql, Long::class.java, *args))

    data class Source(val noteId: String, val segmentIds: List<String>, val texts: List<String>)
}
