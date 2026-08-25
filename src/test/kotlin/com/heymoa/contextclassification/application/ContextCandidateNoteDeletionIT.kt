package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.CreateDelta
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.security.MessageDigest
import java.time.Instant

/**
 * `V31` 이 `context_candidate_evidence` · `context_candidate_anchors` 에서 `transcript_segments`
 * 로 들어가는 FK 를 새로 만들었는데 둘 다 `ON DELETE` 가 없다. 노트 삭제는 `V18` 이 깔아둔
 * `notes → transcription_sessions → transcript_segments` cascade 에 의존하므로, 두 삭제가
 * 한 문장 안에서 엇갈리면 노트를 지울 수 없게 된다.
 *
 * `V18` 이 주석으로 *"빠뜨려도 컴파일이 안 잡는다"* 고 경고한 그 자리다. 기존 노트 삭제 테스트는
 * 전부 목이라 DB 를 안 타므로 여기서만 잡힌다.
 */
class ContextCandidateNoteDeletionIT(
    private val applyService: ApplyContextClassificationRunService,
    private val snapshotService: GetContextClassificationSnapshotService,
    private val deleteNoteService: DeleteNoteService,
    private val fixtures: Fixtures,
    private val sessionRepository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `후보와 근거가 달린 노트도 지울 수 있고 문맥 원장이 함께 사라진다`() {
        val member = fixtures.memberWithNote()
        val noteId = requireNotNull(member.note.id)
        val userId = requireNotNull(member.user.id)
        val segments = segments(noteId)
        val snapshot = snapshotService(noteId, 24, 32, 1)
        applyService(command(noteId, segments, snapshot.snapshotKey))

        assertThat(count("context_candidate_evidence")).isPositive()
        assertThat(count("context_candidate_anchors")).isPositive()

        assertThatCode { deleteNoteService(userId, noteId) }.doesNotThrowAnyException()

        assertThat(count("context_candidates")).isZero()
        assertThat(count("context_candidate_revisions")).isZero()
        assertThat(count("context_candidate_evidence")).isZero()
        assertThat(count("context_candidate_anchors")).isZero()
        assertThat(count("context_classification_runs")).isZero()
        assertThat(count("transcript_segments")).isZero()
    }

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))

    private fun segments(noteId: String): List<Segment> {
        val session = TranscriptionSession.create(noteId, Instant.now().plusSeconds(60))
        session.activate(Instant.now(), 0, 16_000, 1)
        val sessionId = requireNotNull(sessionRepository.save(session).id)
        return (1L..32L).map { sequence ->
            val text = "구간 ${sequence.toString().padStart(2, '0')} 발화"
            val saved = segmentRepository.save(
                TranscriptSegment.create(sessionId, noteId, sequence, text, sequence * 10, sequence * 10 + 9),
            )
            Segment(requireNotNull(saved.id), sequence, text)
        }
    }

    private fun command(
        noteId: String,
        segments: List<Segment>,
        snapshotKey: String,
    ): ApplyContextClassificationCommand {
        val lines = segments.filter { it.sequence >= 10 }.mapIndexed { index, segment ->
            RenderedContextLine(
                line = index + 1,
                source = if (segment.sequence <= 24) ContextLineSource.WINDOW else ContextLineSource.BATCH,
                segmentId = segment.segmentId,
                sequence = segment.sequence,
                startOffset = if (segment.sequence == 10L) 1 else 0,
                endOffset = segment.text.codePointCount(0, segment.text.length),
                renderedTextHash = sha(if (segment.sequence == 10L) segment.text.substring(1) else segment.text),
            )
        }
        return ApplyContextClassificationCommand(
            noteId = noteId,
            runKey = "delete-cascade",
            payloadHash = "delete-cascade".padEnd(64, '0'),
            snapshotKey = snapshotKey,
            fromSequence = 25,
            toSequence = 32,
            contextFromSequence = 1,
            contextFromSequenceOmitted = false,
            renderedLineMap = lines,
            deltas = listOf(
                CreateDelta(
                    0,
                    ContextCandidateKind.DECISION,
                    "25번 구간 결정",
                    listOf(ContextEvidence(ContextEvidenceRole.SUPPORTS, lines.single { it.sequence == 25L }.line)),
                    // anchor 가 있어야 context_candidate_anchors 의 FK 도 같이 걸린다.
                    listOf(lines.single { it.sequence == 24L }.line),
                ),
            ),
            drops = emptyList(),
            partialInvalid = false,
        )
    }

    private fun sha(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private data class Segment(val segmentId: String, val sequence: Long, val text: String)
}
