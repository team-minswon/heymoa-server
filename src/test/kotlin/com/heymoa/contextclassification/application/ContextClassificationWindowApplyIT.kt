package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.CreateDelta
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.tsid.TSID
import io.micrometer.core.instrument.Metrics
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.security.MessageDigest
import java.time.Instant

class ContextClassificationWindowApplyIT(
    private val applyService: ApplyContextClassificationRunService,
    private val snapshotService: GetContextClassificationSnapshotService,
    private val fixtures: Fixtures,
    private val sessionRepository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `snapshot window 1부터 24와 rendered suffix 10부터 24를 같은 snapshotKey로 적용한다`() {
        val source = source()
        val snapshot = snapshotService(source.noteId, 24, 32, 1)

        val runKey = TSID.Factory.getTsid().toString()

        val result = applyService(command(source, snapshot.snapshotKey, runKey, 1, false))

        assertThat(result.status).isEqualTo(ContextClassificationRunStatus.APPLIED)
        assertThat(result.candidateIds).hasSize(1)
        assertThat(status(runKey)).isEqualTo("APPLIED")
    }

    @Test
    fun `legacy field omission은 old producer 40 segment 결정식으로 한정 호환하고 계측한다`() {
        val source = source()
        val snapshot = snapshotService(source.noteId, 24, 32, 1)
        val before = legacyFallbackCount()

        val result = applyService(
            command(source, snapshot.snapshotKey, TSID.Factory.getTsid().toString(), null, true),
        )

        assertThat(result.status).isEqualTo(ContextClassificationRunStatus.APPLIED)
        assertThat(legacyFallbackCount()).isEqualTo(before + 1.0)
    }

    @Test
    fun `명시 null은 legacy fallback을 타지 않고 원 snapshot과 다른 전제를 stale로 닫는다`() {
        val source = source()
        val snapshot = snapshotService(source.noteId, 24, 32, 1)
        val before = legacyFallbackCount()

        val runKey = TSID.Factory.getTsid().toString()

        assertThatThrownBy {
            applyService(command(source, snapshot.snapshotKey, runKey, null, false))
        }.isInstanceOf(ContextTerminalReplayException::class.java)
            .extracting("httpStatus")
            .isEqualTo(409)
        assertThat(status(runKey)).isEqualTo("REJECTED_STALE")
        assertThat(legacyFallbackCount()).isEqualTo(before)
    }

    @Test
    fun `contextFromSequence 범위 위반은 snapshot key 비교 전 invalid로 닫는다`() {
        val source = source()

        val runKey = TSID.Factory.getTsid().toString()

        assertThatThrownBy {
            applyService(command(source, "a".repeat(64), runKey, 0, false))
        }.isInstanceOf(ContextTerminalReplayException::class.java)
            .extracting("httpStatus")
            .isEqualTo(422)
        assertThat(status(runKey)).isEqualTo("REJECTED_INVALID")
    }

    private fun command(
        source: Source,
        snapshotKey: String,
        runKey: String,
        contextFromSequence: Long?,
        omitted: Boolean,
    ): ApplyContextClassificationCommand {
        val renderedSegments = source.segments.filter { it.sequence >= 10 }
        val lines = renderedSegments.mapIndexed { index, segment ->
            val text = segment.text
            val oldestWindow = segment.sequence == 10L
            val startOffset = if (oldestWindow) 1 else 0
            RenderedContextLine(
                line = index + 1,
                source = if (segment.sequence <= 24) ContextLineSource.WINDOW else ContextLineSource.BATCH,
                segmentId = segment.segmentId,
                sequence = segment.sequence,
                startOffset = startOffset,
                endOffset = text.codePointCount(0, text.length),
                renderedTextHash = sha(text.substring(startOffset)),
            )
        }
        val firstBatchLine = lines.single { it.sequence == 25L }.line
        return ApplyContextClassificationCommand(
            noteId = source.noteId,
            runKey = runKey,
            payloadHash = runKey.padEnd(64, '0'),
            snapshotKey = snapshotKey,
            fromSequence = 25,
            toSequence = 32,
            contextFromSequence = contextFromSequence,
            contextFromSequenceOmitted = omitted,
            renderedLineMap = lines,
            deltas = listOf(
                CreateDelta(
                    0,
                    ContextCandidateKind.DECISION,
                    "25번 구간 결정",
                    listOf(ContextEvidence(ContextEvidenceRole.SUPPORTS, firstBatchLine)),
                    emptyList(),
                ),
            ),
            drops = emptyList(),
            partialInvalid = false,
        )
    }

    private fun source(): Source {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val session = TranscriptionSession.create(noteId, Instant.now().plusSeconds(60))
        session.activate(Instant.now(), 0, 16_000, 1)
        val sessionId = requireNotNull(sessionRepository.save(session).id)
        val segments = (1L..32L).map { sequence ->
            val text = "구간 ${sequence.toString().padStart(2, '0')} 발화"
            val saved = segmentRepository.save(
                TranscriptSegment.create(sessionId, noteId, sequence, text, sequence * 10, sequence * 10 + 9),
            )
            Segment(requireNotNull(saved.id), sequence, text)
        }
        return Source(noteId, segments)
    }

    private fun status(runKey: String): String = requireNotNull(
        jdbcTemplate.queryForObject(
            "SELECT status FROM context_classification_runs WHERE run_key = ?",
            String::class.java,
            runKey,
        ),
    )

    private fun legacyFallbackCount(): Double = Metrics.globalRegistry
        .find(ContextClassificationMetrics.LEGACY_CONTEXT_RANGE_OMITTED)
        .counter()
        ?.count()
        ?: 0.0

    private fun sha(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private data class Source(val noteId: String, val segments: List<Segment>)

    private data class Segment(val segmentId: String, val sequence: Long, val text: String)
}
