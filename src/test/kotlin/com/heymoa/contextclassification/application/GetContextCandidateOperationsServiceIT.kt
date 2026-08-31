package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.application.dto.ClassificationDelta
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.ContextShortlistChannel
import com.heymoa.contextclassification.application.dto.CreateDelta
import com.heymoa.contextclassification.application.dto.DroppedContextDelta
import com.heymoa.contextclassification.application.dto.ReaffirmDelta
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.application.dto.ResolveDelta
import com.heymoa.contextclassification.application.dto.ResolveResult
import com.heymoa.contextclassification.application.dto.ShortlistedContextCandidate
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.contextclassification.domain.ContextOperationType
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

class GetContextCandidateOperationsServiceIT(
    private val service: GetContextCandidateOperationsService,
    private val applyService: ApplyContextClassificationRunService,
    private val snapshotService: GetContextClassificationSnapshotService,
    private val fixtures: Fixtures,
    private val sessionRepository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `CREATE operation이 revision과 evidence를 실어 나온다`() {
        val source = source()
        val candidateId = apply(
            source,
            "feed-create",
            listOf(CreateDelta(0, ContextCandidateKind.DECISION, "금요일 배포", listOf(evidence(1)), emptyList())),
        ).candidateIds.single()

        val operations = service(source.noteId, null, 100)

        val operation = operations.single()
        assertThat(operation.operation).isEqualTo(ContextOperationType.CREATE)
        assertThat(operation.candidateId).isEqualTo(candidateId)
        assertThat(operation.addedEvidenceRevision).isNull()
        assertThat(operation.addedEvidence).isEmpty()
        val revision = operation.revisions.single()
        assertThat(revision.candidateId).isEqualTo(candidateId)
        assertThat(revision.revision).isEqualTo(1L)
        assertThat(revision.kind).isEqualTo(ContextCandidateKind.DECISION)
        assertThat(revision.status).isEqualTo(ContextCandidateStatus.OPEN)
        assertThat(revision.closeReason).isNull()
        assertThat(revision.content).isEqualTo("금요일 배포")
        assertThat(revision.createdSequence).isEqualTo(1L)
        val evidenceLink = revision.evidence.single()
        assertThat(evidenceLink.segmentId).isEqualTo(source.segmentIds.first())
        assertThat(evidenceLink.sequence).isEqualTo(1L)
        assertThat(evidenceLink.role).isEqualTo(ContextEvidenceRole.SUPPORTS)
    }

    @Test
    fun `커서 이후만 나오고 limit로 페이지를 가른다`() {
        val source = source()
        val candidateId = apply(
            source,
            "page-create",
            listOf(CreateDelta(0, ContextCandidateKind.DECISION, "금요일 배포", listOf(evidence(1)), emptyList())),
        ).candidateIds.single()
        apply(
            source,
            "page-reaffirm",
            listOf(ReaffirmDelta(0, candidateId, 1, listOf(evidence(2)), emptyList())),
        )

        val firstPage = service(source.noteId, null, 1)
        val secondPage = service(source.noteId, firstPage.single().cursor, 1)
        val end = service(source.noteId, secondPage.single().cursor, 1)

        assertThat(firstPage.single().operation).isEqualTo(ContextOperationType.CREATE)
        assertThat(secondPage.single().operation).isEqualTo(ContextOperationType.REAFFIRM)
        assertThat(end).isEmpty()
    }

    @Test
    fun `REAFFIRM은 revision 없이 추가된 근거만 싣는다`() {
        val source = source()
        val candidateId = apply(
            source,
            "reaffirm-create",
            listOf(CreateDelta(0, ContextCandidateKind.DECISION, "금요일 배포", listOf(evidence(1)), emptyList())),
        ).candidateIds.single()
        apply(
            source,
            "reaffirm-again",
            listOf(ReaffirmDelta(0, candidateId, 1, listOf(evidence(2)), emptyList())),
        )

        val operations = service(source.noteId, null, 100)

        assertThat(operations).hasSize(2)
        val reaffirm = operations.last()
        assertThat(reaffirm.operation).isEqualTo(ContextOperationType.REAFFIRM)
        assertThat(reaffirm.candidateId).isEqualTo(candidateId)
        assertThat(reaffirm.revisions).isEmpty()
        assertThat(reaffirm.addedEvidenceRevision).isEqualTo(1L)
        val added = reaffirm.addedEvidence.single()
        assertThat(added.segmentId).isEqualTo(source.segmentIds.last())
        assertThat(added.sequence).isEqualTo(2L)
        assertThat(added.role).isEqualTo(ContextEvidenceRole.SUPPORTS)
    }

    @Test
    fun `추가된 근거가 없는 REAFFIRM 재전송은 행을 내지 않는다`() {
        val source = source()
        val candidateId = apply(
            source,
            "noop-create",
            listOf(CreateDelta(0, ContextCandidateKind.DECISION, "금요일 배포", listOf(evidence(1)), emptyList())),
        ).candidateIds.single()
        apply(source, "noop-first", listOf(ReaffirmDelta(0, candidateId, 1, listOf(evidence(2)), emptyList())))
        apply(source, "noop-duplicate", listOf(ReaffirmDelta(0, candidateId, 1, listOf(evidence(2)), emptyList())))

        val operations = service(source.noteId, null, 100)

        assertThat(operations.map { it.operation }).containsExactly(
            ContextOperationType.CREATE,
            ContextOperationType.REAFFIRM,
        )
    }

    @Test
    fun `REAFFIRM이 근거를 더해도 이미 나간 행은 그대로다`() {
        val source = source()
        val candidateId = apply(
            source,
            "immutable-create",
            listOf(CreateDelta(0, ContextCandidateKind.DECISION, "금요일 배포", listOf(evidence(1)), emptyList())),
        ).candidateIds.single()
        val before = service(source.noteId, null, 100).single()

        apply(source, "immutable-reaffirm", listOf(ReaffirmDelta(0, candidateId, 1, listOf(evidence(2)), emptyList())))

        val after = service(source.noteId, null, 100)
        assertThat(after.first()).isEqualTo(before)
        assertThat(after.last().operation).isEqualTo(ContextOperationType.REAFFIRM)
    }

    @Test
    fun `RESOLVE는 질문을 닫는 revision과 결과 revision들을 한 행에 싣는다`() {
        val source = source()
        val questionId = apply(
            source,
            "resolve-question",
            listOf(CreateDelta(0, ContextCandidateKind.QUESTION, "언제 배포합니까", listOf(evidence(1)), emptyList())),
        ).candidateIds.single()
        val resolve = apply(
            source,
            "resolve-answer",
            listOf(
                ResolveDelta(
                    0,
                    questionId,
                    1,
                    listOf(
                        ResolveResult(0, ContextCandidateKind.DECISION, "금요일 배포", listOf(evidence(1)), emptyList()),
                        ResolveResult(
                            1,
                            ContextCandidateKind.ACTION_ITEM,
                            "배포 공지 작성",
                            listOf(evidence(2)),
                            emptyList(),
                        ),
                    ),
                ),
            ),
        )
        val resultIds = resolve.candidateIds.filter { it != questionId }

        val operations = service(source.noteId, null, 100)

        assertThat(operations).hasSize(2)
        val resolveRow = operations.last()
        assertThat(resolveRow.operation).isEqualTo(ContextOperationType.RESOLVE)
        assertThat(resolveRow.candidateId).isEqualTo(questionId)
        assertThat(resolveRow.revisions.map { it.candidateId }).containsExactly(
            questionId,
            resultIds[0],
            resultIds[1],
        )
        val question = resolveRow.revisions.first()
        assertThat(question.status).isEqualTo(ContextCandidateStatus.CLOSED)
        assertThat(question.closeReason).isEqualTo(ContextCandidateCloseReason.RESOLVED)
        assertThat(question.evidence).isEmpty()
        assertThat(resolveRow.revisions[1].content).isEqualTo("금요일 배포")
        assertThat(resolveRow.revisions[2].content).isEqualTo("배포 공지 작성")
        assertThat(resolveRow.revisions[2].evidence.single().sequence).isEqualTo(2L)
    }

    @Test
    fun `drop은 행을 만들지 않는다`() {
        val source = source()
        apply(
            source,
            "drop-partial",
            listOf(CreateDelta(0, ContextCandidateKind.DECISION, "금요일 배포", listOf(evidence(1)), emptyList())),
            listOf(DroppedContextDelta(1, "UNKNOWN_LINE")),
        )

        val operations = service(source.noteId, null, 100)

        assertThat(operations.map { it.operation }).containsExactly(ContextOperationType.CREATE)
    }

    @Test
    fun `없는 노트면 NoteNotFoundException을 던진다`() {
        assertThatThrownBy { service("0000000000000", null, 100) }
            .isInstanceOf(NoteNotFoundException::class.java)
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
        deltas: List<ClassificationDelta>,
        drops: List<DroppedContextDelta> = emptyList(),
    ): ContextClassificationRunResult {
        val snapshot = snapshotService(source.noteId, 0, 2, null)
        return applyService(
            ApplyContextClassificationCommand(
                noteId = source.noteId,
                runKey = TestTsid.of(runKey),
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
                deltas = deltas,
                drops = drops,
                partialInvalid = drops.isNotEmpty(),
                shortlist = snapshot.material.candidateHeads.map {
                    ShortlistedContextCandidate(it.ordinal, it.candidateId, ContextShortlistChannel.RECENT)
                },
            ),
        )
    }

    private fun evidence(line: Int) = ContextEvidence(ContextEvidenceRole.SUPPORTS, line)

    private fun sha(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private data class Source(val noteId: String, val segmentIds: List<String>, val texts: List<String>)
}
