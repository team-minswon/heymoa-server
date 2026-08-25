package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.AnalysisCandidateLedgerQueryDao
import com.heymoa.contextclassification.application.ContextClassificationStore
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Instant

class AnalysisCandidateLedgerQueryDaoIT(
    private val queryDao: AnalysisCandidateLedgerQueryDao,
    private val store: ContextClassificationStore,
    private val fixtures: Fixtures,
    private val sessionRepository: TranscriptionSessionJpaRepository,
    private val segmentRepository: TranscriptSegmentJpaRepository,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `닫힌 current revision과 그 evidence를 분석 원장에 그대로 싣는다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val session = sessionRepository.saveAndFlush(
            TranscriptionSession.create(noteId, Instant.parse("2026-08-01T00:00:00Z")),
        )
        val segment = segmentRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(session.id), noteId, 1, "기존 안건을 철회합니다", 0, 1_000),
        )
        val runId = TSID.Factory.getTsid().toString()
        val now = Timestamp.from(Instant.now())
        jdbcTemplate.update(
            """INSERT INTO context_classification_runs
                (id, run_key, note_id, payload_hash, status, created_at, updated_at)
               VALUES (?, ?, ?, ?, 'IN_PROGRESS', ?, ?)""",
            runId,
            TestTsid.of("analysis-ledger-query"),
            noteId,
            "a".repeat(64),
            now,
            now,
        )
        val line = RenderedContextLine(
            line = 1,
            source = ContextLineSource.BATCH,
            segmentId = requireNotNull(segment.id),
            sequence = 1,
            startOffset = 0,
            endOffset = 11,
            renderedTextHash = "b".repeat(64),
        )
        val candidateId = store.createCandidate(
            noteId = noteId,
            runId = runId,
            outputOrdinal = 0,
            operation = "CREATE",
            kind = ContextCandidateKind.DECISION,
            content = "기존 안건을 진행한다",
            evidence = listOf(ContextEvidence(ContextEvidenceRole.SUPPORTS, 1)),
            anchors = emptyList(),
            lines = mapOf(1 to line),
        )
        store.reviseCandidate(
            runId = runId,
            outputOrdinal = 1,
            operation = "RETRACT",
            candidateId = candidateId,
            expectedRevision = 1,
            content = null,
            closeStatus = "CLOSED",
            closeReason = "RETRACTED",
            evidence = listOf(ContextEvidence(ContextEvidenceRole.RETRACTS, 1)),
            anchors = emptyList(),
            lines = mapOf(1 to line),
        )

        val candidate = queryDao.findCurrentByNoteId(noteId).single()

        assertThat(candidate.candidateId).isEqualTo(candidateId)
        assertThat(candidate.revision).isEqualTo(2)
        assertThat(candidate.kind).isEqualTo(ContextCandidateKind.DECISION)
        assertThat(candidate.status).isEqualTo(ContextCandidateStatus.CLOSED)
        assertThat(candidate.closeReason).isEqualTo(ContextCandidateCloseReason.RETRACTED)
        assertThat(candidate.content).isEqualTo("기존 안건을 진행한다")
        assertThat(candidate.evidenceLinks.single().segmentId).isEqualTo(segment.id)
        assertThat(candidate.evidenceLinks.single().sequence).isEqualTo(1)
        assertThat(candidate.evidenceLinks.single().role).isEqualTo(ContextEvidenceRole.RETRACTS)
        assertThat(candidate.aiSemanticRevisionCount).isEqualTo(1)
    }
}
