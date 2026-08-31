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
import com.heymoa.support.fixture.TestTsid
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.security.MessageDigest
import java.time.Instant

class ContextClassificationAtomicityIT(
    private val applyService: ApplyContextClassificationRunService,
    private val snapshotService: GetContextClassificationSnapshotService,
    private val runRepository: ContextClassificationRunRepository,
    private val fixtures: Fixtures,
    private val sessionRepository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `apply 중 실패하면 rejected invalid만 남고 candidate와 outbox는 모두 rollback한다`() {
        val source = source()
        val snapshot = snapshotService(source.noteId, 0, 1, null)
        val command = command(
            source,
            snapshot.snapshotKey,
            "rollback-run",
            listOf(
                CreateDelta(0, ContextCandidateKind.DECISION, "정상 후보", listOf(evidence()), emptyList()),
                CreateDelta(1, ContextCandidateKind.DECISION, "근거 없는 후보", emptyList(), emptyList()),
            ),
        )

        assertThatThrownBy { applyService(command) }.isInstanceOf(ContextTerminalReplayException::class.java)

        assertThat(count("context_candidates")).isZero()
        assertThat(count("context_candidate_revisions")).isZero()
        assertThat(count("context_outbox_events")).isZero()
        assertThat(count("context_classification_batch_outbox_events")).isZero()
        val run = runRepository.findByRunKey(TestTsid.of("rollback-run"))
        assertThat(run?.status).isEqualTo(ContextClassificationRunStatus.REJECTED_INVALID)
        // 사유 식별자가 행에 남아 로그가 유실돼도 지난 거절을 되짚을 수 있다 (APP-507).
        assertThat(run?.rejectionReason).isEqualTo(ContextApplyRejectReason.EVIDENCE_COUNT_INVALID.name)
    }

    @Test
    fun `재계산 payloadHash가 다르면 tx1 run도 만들지 않는다`() {
        val source = source()
        val snapshot = snapshotService(source.noteId, 0, 1, null)
        val command = command(
            source,
            snapshot.snapshotKey,
            "hash-rejected-before-tx1",
            listOf(CreateDelta(0, ContextCandidateKind.DECISION, "후보", listOf(evidence()), emptyList())),
        ).copy(calculatedPayloadHash = "f".repeat(64))

        assertThatThrownBy { applyService(command) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
            .hasFieldOrPropertyWithValue("reason", ContextApplyRejectReason.PAYLOAD_HASH_MISMATCH)

        assertThat(runRepository.findByRunKey(TestTsid.of("hash-rejected-before-tx1"))).isNull()
        assertThat(count("context_candidates")).isZero()
    }

    @Test
    fun `terminal run 재전송은 ledger와 outbox를 늘리지 않고 같은 응답을 replay한다`() {
        val source = source()
        val snapshot = snapshotService(source.noteId, 0, 1, null)
        val command = command(
            source,
            snapshot.snapshotKey,
            "terminal-replay",
            listOf(CreateDelta(0, ContextCandidateKind.DECISION, "후보", listOf(evidence()), emptyList())),
        )
        val first = applyService(command)
        val firstTerminalBody = runRepository.findByRunKey(TestTsid.of("terminal-replay"))?.terminalBody

        val second = applyService(command)

        assertThat(second).isEqualTo(first)
        assertThat(count("context_candidates")).isEqualTo(1)
        assertThat(count("context_candidate_revisions")).isEqualTo(1)
        assertThat(count("context_outbox_events")).isEqualTo(1)
        assertThat(count("context_classification_batch_outbox_events")).isEqualTo(1)
        assertThat(runRepository.findByRunKey(TestTsid.of("terminal-replay"))?.terminalBody)
            .isEqualTo(firstTerminalBody)
            .contains("\"status\":\"APPLIED\"")
    }

    @Test
    fun `낡은 snapshot은 terminal REJECTED_STALE로 남고 재전송도 같은 오류를 replay한다`() {
        val source = source()
        val command = command(
            source,
            "f".repeat(64),
            "stale-replay",
            listOf(CreateDelta(0, ContextCandidateKind.DECISION, "후보", listOf(evidence()), emptyList())),
        )

        repeat(2) {
            assertThatThrownBy { applyService(command) }
                .isInstanceOf(ContextTerminalReplayException::class.java)
        }

        assertThat(runRepository.findByRunKey(TestTsid.of("stale-replay"))?.status)
            .isEqualTo(ContextClassificationRunStatus.REJECTED_STALE)
        val rejectedRun = runRepository.findByRunKey(TestTsid.of("stale-replay"))
        assertThat(rejectedRun?.terminalHttpStatus).isEqualTo(409)
        assertThat(rejectedRun?.terminalErrorCode).isEqualTo("CONTEXT_SNAPSHOT_STALE")
        assertThat(rejectedRun?.terminalBody).isEqualTo(
            """{"success":false,"data":null,"error":{"code":"CONTEXT_SNAPSHOT_STALE","message":"분석 입력이 최신이 아닙니다.","details":null}}""",
        )
        assertThat(count("context_candidates")).isZero()
        assertThat(count("context_outbox_events")).isZero()
        assertThat(count("context_classification_batch_outbox_events")).isZero()
    }

    @Test
    fun `빈 정상 결과도 exact range batch outbox를 한 건 저장한다`() {
        val source = source()
        val snapshot = snapshotService(source.noteId, 0, 1, null)

        val result = applyService(command(source, snapshot.snapshotKey, "empty-applied", emptyList()))

        assertThat(result.status).isEqualTo(ContextClassificationRunStatus.APPLIED)
        assertThat(count("context_outbox_events")).isZero()
        val row = jdbcTemplate.queryForMap(
            "SELECT type, event_version, payload FROM context_classification_batch_outbox_events",
        )
        assertThat(row["type"]).isEqualTo("CONTEXT_CLASSIFICATION_BATCH_APPLIED")
        assertThat(row["event_version"]).isEqualTo(1)
        assertThat(row["payload"].toString())
            .contains("\"runKey\":\"${TestTsid.of("empty-applied")}\"")
            .contains("\"applyStatus\":\"APPLIED\"")
            .contains("\"fromSequence\":1")
            .contains("\"toSequence\":1")
            .contains("\"fromStartedAtMs\":0")
            .contains("\"toEndedAtMs\":100")
    }

    @Test
    fun `toSequence 뒤에 새 segment가 쌓여도 기존 snapshot apply는 성공한다`() {
        val source = source()
        val snapshot = snapshotService(source.noteId, 0, 1, null)
        segmentRepository.save(
            TranscriptSegment.create(source.sessionId, source.noteId, 2, "추가 발화", 101, 200),
        )

        val result = applyService(
            command(
                source,
                snapshot.snapshotKey,
                "later-segment",
                listOf(CreateDelta(0, ContextCandidateKind.DECISION, "후보", listOf(evidence()), emptyList())),
            ),
        )

        assertThat(result.status).isEqualTo(ContextClassificationRunStatus.APPLIED)
    }

    private fun source(): Source {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val session = TranscriptionSession.create(noteId, Instant.now().plusSeconds(60))
        session.activate(Instant.now(), 0, 16_000, 1)
        val savedSession = sessionRepository.save(session)
        val segment = segmentRepository.save(
            TranscriptSegment.create(requireNotNull(savedSession.id), noteId, 1, "결정합니다", 0, 100),
        )
        return Source(noteId, requireNotNull(savedSession.id), requireNotNull(segment.id))
    }

    private fun command(source: Source, snapshotKey: String, runKey: String, deltas: List<CreateDelta>) =
        ApplyContextClassificationCommand(
            noteId = source.noteId,
            runKey = TestTsid.of(runKey),
            payloadHash = runKey.padEnd(64, '0'),
            snapshotKey = snapshotKey,
            fromSequence = 1,
            toSequence = 1,
            renderedLineMap = listOf(
                RenderedContextLine(1, ContextLineSource.BATCH, source.segmentId, 1, 0, 5, sha("결정합니다")),
            ),
            deltas = deltas,
            drops = emptyList(),
            partialInvalid = false,
        )

    private fun evidence() = ContextEvidence(ContextEvidenceRole.SUPPORTS, 1)

    private fun sha(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun count(table: String): Long =
        requireNotNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $table", Long::class.java))

    data class Source(val noteId: String, val sessionId: String, val segmentId: String)
}
