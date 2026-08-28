package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.AmendDelta
import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.application.dto.ContextCandidateOperation
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionSource
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.ContextShortlistChannel
import com.heymoa.contextclassification.application.dto.CorrectDelta
import com.heymoa.contextclassification.application.dto.CreateDelta
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.application.dto.ResolveDelta
import com.heymoa.contextclassification.application.dto.ResolveResult
import com.heymoa.contextclassification.application.dto.ShortlistedContextCandidate
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.note.application.exception.NoteNotFoundException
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
import java.security.MessageDigest
import java.time.Instant

class GetContextCandidateRevisionsServiceIT(
    private val service: GetContextCandidateRevisionsService,
    private val candidatesService: GetContextCandidatesService,
    private val applyService: ApplyContextClassificationRunService,
    private val snapshotService: GetContextClassificationSnapshotService,
    private val fixtures: Fixtures,
    private val sessionRepository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `RESOLVE question과 결과 revision은 operation과 저장 snapshot을 그대로 반환한다`() {
        val member = fixtures.memberWithNote()
        val source = source(member.noteId)
        val questionId = apply(
            source,
            "question",
            listOf(CreateDelta(0, ContextCandidateKind.QUESTION, "언제 배포합니까", evidence(), emptyList())),
        ).candidateIds.single()
        val resolve = apply(
            source,
            "resolve",
            listOf(
                ResolveDelta(
                    0,
                    questionId,
                    1,
                    listOf(ResolveResult(0, ContextCandidateKind.DECISION, "금요일 배포", evidence(), emptyList())),
                ),
            ),
        )
        val resultId = resolve.candidateIds.single { it != questionId }

        val question = service(member.userId, member.noteId, questionId)
        val result = service(member.userId, member.noteId, resultId)

        assertThat(question.revisions.map { it.revision }).containsExactly(1L, 2L)
        assertThat(question.revisions.last()).extracting(
            { it.operation },
            { it.status },
            { it.closeReason },
            { it.aiSemanticRevisionCount },
            { it.resolvesCandidateId },
        ).containsExactly(
            ContextCandidateOperation.RESOLVE,
            ContextCandidateStatus.CLOSED,
            ContextCandidateCloseReason.RESOLVED,
            1,
            null,
        )
        assertThat(result.revisions.single()).extracting(
            { it.operation },
            { it.status },
            { it.closeReason },
            { it.aiSemanticRevisionCount },
            { it.revisionSource },
            { it.resolvesCandidateId },
        ).containsExactly(
            ContextCandidateOperation.RESOLVE,
            ContextCandidateStatus.OPEN,
            null,
            0,
            ContextCandidateRevisionSource.LIVE,
            questionId,
        )
    }

    @Test
    fun `없는 candidate와 다른 note candidate은 같은 not found로 숨긴다`() {
        val member = fixtures.memberWithNote()
        val other = fixtures.memberWithNote()
        val source = source(other.noteId)
        val otherCandidateId = apply(
            source,
            "other",
            listOf(CreateDelta(0, ContextCandidateKind.DECISION, "다른 노트 결정", evidence(), emptyList())),
        ).candidateIds.single()

        assertThatThrownBy { service(member.userId, member.noteId, "0HZX2K7M9Q4AB") }
            .isInstanceOf(NoteNotFoundException::class.java)
        assertThatThrownBy { service(member.userId, member.noteId, otherCandidateId) }
            .isInstanceOf(NoteNotFoundException::class.java)
    }

    @Test
    fun `RESOLVE result의 후속 revision도 Question lineage와 각 operation을 보존한다`() {
        val member = fixtures.memberWithNote()
        val source = source(member.noteId)
        val questionId = apply(
            source,
            "lineage-question",
            listOf(CreateDelta(0, ContextCandidateKind.QUESTION, "언제 배포합니까", evidence(), emptyList())),
        ).candidateIds.single()
        val resultId = apply(
            source,
            "lineage-resolve",
            listOf(
                ResolveDelta(
                    0,
                    questionId,
                    1,
                    listOf(ResolveResult(0, ContextCandidateKind.DECISION, "금요일 배포", evidence(), emptyList())),
                ),
            ),
        ).candidateIds.single { it != questionId }
        apply(
            source,
            "lineage-amend",
            listOf(AmendDelta(0, resultId, 1, "다음 주 금요일 배포", evidence(), emptyList())),
        )
        apply(
            source,
            "lineage-correct",
            listOf(
                CorrectDelta(
                    0,
                    resultId,
                    2,
                    "다음 주 목요일 배포",
                    listOf(
                        ContextEvidence(ContextEvidenceRole.SUPPORTS, 1),
                        ContextEvidence(ContextEvidenceRole.REFUTES, 1),
                    ),
                    emptyList(),
                ),
            ),
        )

        val head = candidatesService(member.userId, member.noteId).candidates.single { it.candidateId == resultId }
        val history = service(member.userId, member.noteId, resultId).revisions

        assertThat(head.revision).isEqualTo(3L)
        assertThat(head.operation).isEqualTo(ContextCandidateOperation.CORRECT)
        assertThat(head.resolvesCandidateId).isEqualTo(questionId)
        assertThat(history.map { it.operation }).containsExactly(
            ContextCandidateOperation.RESOLVE,
            ContextCandidateOperation.AMEND,
            ContextCandidateOperation.CORRECT,
        )
        assertThat(history.map { it.resolvesCandidateId }).containsExactly(questionId, questionId, questionId)
    }

    private fun source(noteId: String): Source {
        val session = TranscriptionSession.create(noteId, Instant.now().plusSeconds(60))
        session.activate(Instant.now(), 0, 16_000, 1)
        val savedSession = sessionRepository.save(session)
        val segment = segmentRepository.save(
            TranscriptSegment.create(requireNotNull(savedSession.id), noteId, 1, "배포를 논의합니다", 10, 20),
        )
        return Source(noteId, requireNotNull(segment.id))
    }

    private fun evidence() = listOf(ContextEvidence(ContextEvidenceRole.SUPPORTS, 1))

    private fun apply(
        source: Source,
        runKey: String,
        deltas: List<com.heymoa.contextclassification.application.dto.ClassificationDelta>,
    ): ContextClassificationRunResult {
        val snapshot = snapshotService(source.noteId, 0, 1, null)
        return applyService(
            ApplyContextClassificationCommand(
                noteId = source.noteId,
                runKey = TestTsid.of(runKey),
                payloadHash = runKey.padEnd(64, '0'),
                snapshotKey = snapshot.snapshotKey,
                fromSequence = 1,
                toSequence = 1,
                renderedLineMap = listOf(
                    RenderedContextLine(1, ContextLineSource.BATCH, source.segmentId, 1, 0, 9, sha("배포를 논의합니다")),
                ),
                deltas = deltas,
                drops = emptyList(),
                partialInvalid = false,
                shortlist = snapshot.material.candidateHeads.map {
                    ShortlistedContextCandidate(it.ordinal, it.candidateId, ContextShortlistChannel.RECENT)
                },
            ),
        )
    }

    private fun sha(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private data class Source(val noteId: String, val segmentId: String)
}
