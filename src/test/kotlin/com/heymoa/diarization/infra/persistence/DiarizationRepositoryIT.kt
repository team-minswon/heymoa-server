package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.application.DiarizationTurnRepository
import com.heymoa.diarization.application.SegmentSpeakerAssignmentRepository
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationSegmentMapping
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.diarization.domain.SegmentSpeakerAssignment
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/** 화자 분리 묶음의 모델 ↔ 엔티티 저장 규약(APP-948)을 지킨다. 새 Spring 컨텍스트를 띄우지 않는다. */
class DiarizationRepositoryIT(
    private val jobs: DiarizationJobRepository,
    private val turns: DiarizationTurnRepository,
    private val speakers: SpeakerAssignmentRepository,
    private val segmentSpeakers: SegmentSpeakerAssignmentRepository,
    private val participants: NoteParticipantRepository,
    private val segments: TranscriptSegmentRepository,
    private val fixtures: Fixtures,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)
    private val at = Instant.parse("2026-10-08T00:00:00Z")

    @Test
    fun `잡을 저장하면 식별자가 채워진 모델을 돌려주고 넘긴 모델은 그대로다`() {
        val unsaved = DiarizationJob.create(requireNotNull(fixtures.noteOnly().id), 3)

        val saved = jobs.save(unsaved)

        assertThat(unsaved.id).isNull()
        assertThat(saved.id).isNotNull()
        assertThat(saved.participantCount).isEqualTo(3)
        assertThat(saved.stage).isEqualTo(DiarizationStage.READY)
    }

    @Test
    fun `바꾼 잡은 저장해야 반영된다`() {
        val saved = jobs.save(DiarizationJob.create(requireNotNull(fixtures.noteOnly().id)))
        val id = requireNotNull(saved.id)

        saved.awaitReview(DiarizationOutcome.FAILED, "업체 실패")
        assertThat(requireNotNull(jobs.findById(id)).stage).isEqualTo(DiarizationStage.READY)

        jobs.save(saved)
        val reloaded = requireNotNull(jobs.findById(id))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(reloaded.outcome).isEqualTo(DiarizationOutcome.FAILED)
        assertThat(reloaded.failureReason).isEqualTo("업체 실패")
    }

    @Test
    fun `처리 대상은 라벨 없는 줄까지 같은 순서로 되읽히고 다시 저장해도 늘지 않는다`() {
        val noteId = fixtures.memberWithNote().noteId
        val sessionId = requireNotNull(fixtures.session(noteId).id)
        val segmentIds = (1L..2L).map {
            requireNotNull(
                segments.save(
                    TranscriptSegment.create(
                        sessionId,
                        noteId,
                        it,
                        "발언 $it",
                        it * 1_000,
                        it * 1_000 + 500,
                    ),
                ).id,
            )
        }
        val mapped =
            listOf(DiarizationSegmentMapping(segmentIds[0], "A"), DiarizationSegmentMapping(segmentIds[1], null))
        val saved = jobs.save(DiarizationJob.create(noteId).apply { completeMapping(mapped, at) })

        jobs.save(requireNotNull(jobs.findById(requireNotNull(saved.id))))

        assertThat(tx.execute { jobs.findByNoteId(noteId)?.mappingResult }).containsExactlyElementsOf(mapped)
    }

    @Test
    fun `집은 잡은 조립 중이 되어 저장되고 다시 집히지 않는다`() {
        val id = requireNotNull(jobs.save(DiarizationJob.create(requireNotNull(fixtures.noteOnly().id))).id)

        val claimed = tx.execute { jobs.claimNext("a", at, at.plusSeconds(60)) }

        assertThat(claimed?.id).isEqualTo(id)
        assertThat(claimed?.stage).isEqualTo(DiarizationStage.ASSEMBLING)
        assertThat(requireNotNull(jobs.findById(id)).leaseOwner).isEqualTo("a")
        assertThat(tx.execute { jobs.claimNext("b", at, at.plusSeconds(60)) }).isNull()
    }

    @Test
    fun `turn 을 저장하면 식별자가 채워진 모델을 돌려주고 시작 순서로 읽힌다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val jobId = requireNotNull(jobs.save(DiarizationJob.create(noteId)).id)
        val later = DiarizationTurn.create(jobId, noteId, "B", 5_000, 9_000)

        val saved = turns.saveAll(listOf(later, DiarizationTurn.create(jobId, noteId, "A", 0, 4_000)))

        assertThat(later.id).isNull()
        assertThat(saved).allSatisfy { assertThat(it.id).isNotNull() }
        assertThat(turns.findAllByJobId(jobId).map { it.speakerLabel }).containsExactly("A", "B")
    }

    @Test
    fun `화자 지정은 바꾼 뒤 저장해야 반영된다`() {
        val f = fixtures.memberWithNote()
        val other = requireNotNull(fixtures.user().id)
        val saved = speakers.save(SpeakerAssignment.create(f.noteId, "A", null, f.userId))

        saved.assignTo(null, other)
        assertThat(requireNotNull(speakers.findByNoteIdAndSpeakerLabel(f.noteId, "A")).editedByUserId)
            .isEqualTo(f.userId)

        speakers.save(saved)
        assertThat(requireNotNull(speakers.findByNoteIdAndSpeakerLabel(f.noteId, "A")).editedByUserId)
            .isEqualTo(other)
    }

    @Test
    fun `발화 화자 지정을 지우면 다시 읽히지 않는다`() {
        val f = fixtures.memberWithNote()
        val sessionId = requireNotNull(fixtures.session(f.noteId).id)
        val segmentId = requireNotNull(segments.save(TranscriptSegment.create(sessionId, f.noteId, 1, "발언", 0, 500)).id)
        val participantId =
            requireNotNull(participants.saveAll(listOf(NoteParticipant.member(f.noteId, f.userId))).single().id)
        val saved = segmentSpeakers.save(SegmentSpeakerAssignment.create(f.noteId, segmentId, participantId, f.userId))
        assertThat(segmentSpeakers.findBySegmentId(segmentId)?.id).isEqualTo(saved.id)

        segmentSpeakers.delete(saved)

        assertThat(segmentSpeakers.findBySegmentId(segmentId)).isNull()
    }
}
