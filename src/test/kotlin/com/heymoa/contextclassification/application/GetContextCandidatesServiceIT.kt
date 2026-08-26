package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.AmendDelta
import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.application.dto.ClassificationDelta
import com.heymoa.contextclassification.application.dto.ContextCandidateOperation
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionSource
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.ContextShortlistChannel
import com.heymoa.contextclassification.application.dto.CreateDelta
import com.heymoa.contextclassification.application.dto.DroppedContextDelta
import com.heymoa.contextclassification.application.dto.ReaffirmDelta
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.application.dto.RetractDelta
import com.heymoa.contextclassification.application.dto.ShortlistedContextCandidate
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.security.MessageDigest
import java.time.Instant

class GetContextCandidatesServiceIT(
    private val service: GetContextCandidatesService,
    private val revisionsService: GetContextCandidateRevisionsService,
    private val queryDao: ContextCandidateViewerQueryDao,
    private val applyService: ApplyContextClassificationRunService,
    private val snapshotService: GetContextClassificationSnapshotService,
    private val fixtures: Fixtures,
    private val sessionRepository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `head와 evidence 및 성공 run range를 저장 순서와 snapshot 값으로 조회한다`() {
        val member = fixtures.memberWithNote()
        val source = source(member.noteId)
        val firstId = apply(
            source,
            "head",
            listOf(
                CreateDelta(
                    0,
                    ContextCandidateKind.DECISION,
                    "첫 결정",
                    listOf(
                        ContextEvidence(ContextEvidenceRole.SUPPORTS, 1),
                        ContextEvidence(ContextEvidenceRole.REFERENCES, 3),
                    ),
                    emptyList(),
                ),
            ),
        ).candidateIds.single()
        val secondId = apply(
            source,
            "partial",
            listOf(
                CreateDelta(
                    0,
                    ContextCandidateKind.ACTION_ITEM,
                    "두 번째 할 일",
                    listOf(ContextEvidence(ContextEvidenceRole.SUPPORTS, 2)),
                    emptyList(),
                ),
            ),
            listOf(DroppedContextDelta(1, "UNKNOWN_LINE")),
        ).candidateIds.single()
        apply(
            source,
            "amend",
            listOf(
                AmendDelta(
                    0,
                    secondId,
                    1,
                    "보강한 두 번째 할 일",
                    listOf(
                        ContextEvidence(ContextEvidenceRole.SUPPORTS, 2),
                        ContextEvidence(ContextEvidenceRole.REFERENCES, 3),
                    ),
                    emptyList(),
                ),
            ),
        )
        apply(
            source,
            "close",
            listOf(
                RetractDelta(
                    0,
                    firstId,
                    1,
                    listOf(ContextEvidence(ContextEvidenceRole.RETRACTS, 3)),
                    emptyList(),
                ),
            ),
        )
        val normalEmpty = apply(source, "normal-empty", emptyList())
        apply(source, "rejected", emptyList(), listOf(DroppedContextDelta(0, "SCHEMA_INVALID")))

        val result = service(member.userId, member.noteId)

        assertThat(result.candidates.map { it.candidateId }).containsExactly(firstId, secondId)
        assertThat(result.candidates[0]).extracting(
            { it.revision },
            { it.operation },
            { it.status },
            { it.closeReason },
            { it.aiSemanticRevisionCount },
            { it.revisionSource },
            { it.resolvesCandidateId },
        ).containsExactly(
            2L,
            ContextCandidateOperation.RETRACT,
            ContextCandidateStatus.CLOSED,
            ContextCandidateCloseReason.RETRACTED,
            1,
            ContextCandidateRevisionSource.LIVE,
            null,
        )
        assertThat(result.candidates[1].evidenceLinks.map { Triple(it.sequence, it.segmentId, it.role) })
            .containsExactly(
                Triple(2L, source.segmentIds[1], ContextEvidenceRole.SUPPORTS),
                Triple(3L, source.segmentIds[2], ContextEvidenceRole.REFERENCES),
            )
        assertThat(result.appliedRanges.associate { it.runKey to it.applyStatus })
            .containsExactlyInAnyOrderEntriesOf(
                mapOf(
                    TestTsid.of("amend") to ContextClassificationRunStatus.APPLIED,
                    TestTsid.of("close") to ContextClassificationRunStatus.APPLIED,
                    TestTsid.of("head") to ContextClassificationRunStatus.APPLIED,
                    TestTsid.of("normal-empty") to ContextClassificationRunStatus.APPLIED,
                    TestTsid.of("partial") to ContextClassificationRunStatus.PARTIAL_RECORDED,
                ),
            )
        assertThat(result.appliedRanges.single { it.runKey == TestTsid.of("normal-empty") }).extracting(
            { it.fromStartedAtMs },
            { it.toEndedAtMs },
            { it.appliedAt },
        ).containsExactly(10L, 60L, normalEmpty.appliedAt)
    }

    @Test
    fun `멤버가 아니면 candidate 조회 전에 접근을 거부한다`() {
        val member = fixtures.memberWithNote()
        val outsider = fixtures.user()

        assertThatThrownBy { service(requireNotNull(outsider.id), member.noteId) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    @Test
    fun `relay transcript metadata는 같은 note segment만 sequence 순서로 반환한다`() {
        val member = fixtures.memberWithNote()
        val source = source(member.noteId)
        val other = source(fixtures.memberWithNote().noteId)

        val metadata = queryDao.findTranscriptDisplayMetadata(
            member.noteId,
            listOf(source.segmentIds[2], other.segmentIds[0], source.segmentIds[0]),
        )

        assertThat(metadata.map { it.segmentId }).containsExactly(source.segmentIds[0], source.segmentIds[2])
        assertThat(metadata.map { it.sequence }).containsExactly(1L, 3L)
        assertThat(metadata.map { it.startedAtMs }).containsExactly(10L, 50L)
        assertThat(metadata.map { it.endedAtMs }).containsExactly(20L, 60L)
        assertThat(metadata.map { it.text }).containsExactly("첫 문장", "세 번째 문장")
    }

    @Test
    fun `REAFFIRM은 head의 last evidence sequence만 보강하고 revision snapshot은 보존한다`() {
        val member = fixtures.memberWithNote()
        val source = source(member.noteId)
        val candidateId = apply(
            source,
            "reaffirm-create",
            listOf(CreateDelta(0, ContextCandidateKind.DECISION, "보강할 결정", evidence(1), emptyList())),
        ).candidateIds.single()
        apply(
            source,
            "reaffirm",
            listOf(ReaffirmDelta(0, candidateId, 1, evidence(3), emptyList())),
        )

        val head = service(member.userId, member.noteId).candidates.single { it.candidateId == candidateId }
        val history = revisionsService(member.userId, member.noteId, candidateId).revisions.single()

        assertThat(head.lastEvidenceSequence).isEqualTo(3L)
        assertThat(history.lastEvidenceSequence).isEqualTo(1L)
        assertThat(history.evidenceLinks.map { it.sequence }).containsExactly(1L, 3L)
    }

    private fun source(noteId: String): Source {
        val session = TranscriptionSession.create(noteId, Instant.now().plusSeconds(60))
        session.activate(Instant.now(), 0, 16_000, 1)
        val savedSession = sessionRepository.save(session)
        val segments = listOf(
            TranscriptSegment.create(requireNotNull(savedSession.id), noteId, 1, "첫 문장", 10, 20),
            TranscriptSegment.create(requireNotNull(savedSession.id), noteId, 2, "두 번째 문장", 30, 40),
            TranscriptSegment.create(requireNotNull(savedSession.id), noteId, 3, "세 번째 문장", 50, 60),
        ).map(segmentRepository::save)
        return Source(noteId, segments.map { requireNotNull(it.id) })
    }

    private fun apply(
        source: Source,
        runKey: String,
        deltas: List<ClassificationDelta>,
        drops: List<DroppedContextDelta> = emptyList(),
    ): ContextClassificationRunResult {
        val snapshot = snapshotService(source.noteId, 0, 3, null)
        return applyService(
            ApplyContextClassificationCommand(
                noteId = source.noteId,
                runKey = TestTsid.of(runKey),
                payloadHash = runKey.padEnd(64, '0'),
                snapshotKey = snapshot.snapshotKey,
                fromSequence = 1,
                toSequence = 3,
                renderedLineMap = source.segmentIds.mapIndexed { index, segmentId ->
                    val text = listOf("첫 문장", "두 번째 문장", "세 번째 문장")[index]
                    RenderedContextLine(
                        index + 1,
                        ContextLineSource.BATCH,
                        segmentId,
                        index + 1L,
                        0,
                        text.length,
                        sha(text),
                    )
                },
                deltas = deltas,
                drops = drops,
                partialInvalid = drops.isNotEmpty(),
                shortlist = snapshot.material.candidateHeads.map {
                    ShortlistedContextCandidate(it.ordinal, it.candidateId, ContextShortlistChannel.RECENT)
                },
            ),
        )
    }

    private fun sha(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun evidence(line: Int) = listOf(ContextEvidence(ContextEvidenceRole.SUPPORTS, line))

    private data class Source(val noteId: String, val segmentIds: List<String>)
}
