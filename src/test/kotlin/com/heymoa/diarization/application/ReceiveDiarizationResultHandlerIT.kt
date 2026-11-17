package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.DiarizationApiResult
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.note.application.NoteRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import jakarta.persistence.EntityManager
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class ReceiveDiarizationResultHandlerIT(
    private val handler: ReceiveDiarizationResultHandler,
    private val fixtures: Fixtures,
    private val jobs: DiarizationJobRepository,
    private val turns: DiarizationTurnRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val audio: AudioObjectRepository,
    private val transactionManager: PlatformTransactionManager,
    private val entityManager: EntityManager,
    private val noteRepository: NoteRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `저장 트랜잭션 실패는 라벨과 처리 출처와 성공을 함께 되돌립니다`() {
        val at = Instant.parse("2026-09-01T00:00:00Z")
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val session = sessions.save(TranscriptionSession.create(noteId, null, at.plusSeconds(600)))
        session.activate(at, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        sessions.save(session)
        val sessionId = requireNotNull(session.id)
        audio.save(
            AudioObject.create(
                sessionId,
                0,
                "test/audio.pcm",
                20L * CaptureContract.SAMPLE_RATE * CaptureContract.BYTES_PER_SAMPLE,
                "checksum",
                0,
                19,
                0,
            ),
        )
        val segmentId = requireNotNull(
            segments.save(TranscriptSegment.create(sessionId, noteId, 1, "발화", 0, 1_000)).id,
        )
        val job = jobs.save(DiarizationJob.create(noteId).apply { recordSubmitted("rollback", at) })
        val response = DiarizationApiResult(
            "rollback",
            "succeeded",
            DiarizationApiResult.Output(listOf(DiarizationApiResult.Turn("SPEAKER_00", 0.0, 3.0))),
        )

        assertThatThrownBy {
            TransactionTemplate(transactionManager).executeWithoutResult {
                handler.receive(response, """{"jobId":"rollback"}""", DiarizationJob.ORIGIN_WEBHOOK)
                entityManager.flush()
                assertThat(segments.findByNoteIdAndId(noteId, segmentId)?.speakerLabel).isEqualTo("A")
                assertThat(jobs.findByNoteId(noteId)?.mappingResult).hasSize(1)
                error("저장 실패 주입")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        val reloaded = requireNotNull(jobs.findByNoteId(noteId))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.SUBMITTED)
        assertThat(reloaded.outcome).isNull()
        assertThat(reloaded.mappingResult).isNull()
        assertThat(reloaded.rawResult).isNull()
        assertThat(segments.findByNoteIdAndId(noteId, segmentId)?.speakerLabel).isNull()
        assertThat(turns.countByJobId(requireNotNull(job.id))).isZero()
    }

    @Test
    fun `업체가 합본 밖을 가리키는 turn 은 그것만 버리고 나머지로 끝낸다`() {
        val at = Instant.parse("2026-09-01T00:00:00Z")
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val session = sessions.save(TranscriptionSession.create(noteId, null, at.plusSeconds(600)))
        session.activate(at, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        sessions.save(session)
        audio.save(
            AudioObject.create(
                requireNotNull(session.id),
                0,
                "test/audio.pcm",
                20L * CaptureContract.SAMPLE_RATE * CaptureContract.BYTES_PER_SAMPLE,
                "checksum",
                0,
                19,
                0,
            ),
        )
        val job = jobs.save(DiarizationJob.create(noteId).apply { recordSubmitted("outside", at) })
        val response = DiarizationApiResult(
            "outside",
            "succeeded",
            DiarizationApiResult.Output(
                listOf(
                    DiarizationApiResult.Turn("SPEAKER_00", 0.0, 3.0),
                    DiarizationApiResult.Turn("SPEAKER_01", 25.0, 27.0),
                ),
            ),
        )

        handler.receive(response, "{}", DiarizationJob.ORIGIN_WEBHOOK)

        assertThat(turns.countByJobId(requireNotNull(job.id))).isEqualTo(1)
        assertThat(jobs.findByNoteId(noteId)?.outcome).isEqualTo(DiarizationOutcome.SUCCEEDED)
    }

    /**
     * 노트 삭제는 노트를 잠근 뒤 잡을 cascade 로 지우고, 수신은 잡을 잠근 뒤 노트를 가리키는
     * turn 을 넣는다. 잠그는 순서가 엇갈리면 둘이 서로 물려 한쪽이 교착으로 죽는다.
     */
    @Test
    fun `노트 삭제와 결과 수신이 서로 물리지 않는다`() {
        val at = Instant.parse("2026-09-01T00:00:00Z")
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val session = sessions.save(TranscriptionSession.create(noteId, null, at.plusSeconds(600)))
        session.activate(at, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        sessions.save(session)
        audio.save(
            AudioObject.create(
                requireNotNull(session.id),
                0,
                "test/audio.pcm",
                20L * CaptureContract.SAMPLE_RATE * CaptureContract.BYTES_PER_SAMPLE,
                "checksum",
                0,
                19,
                0,
            ),
        )
        jobs.save(DiarizationJob.create(noteId).apply { recordSubmitted("deadlock", at) })
        val response = DiarizationApiResult(
            "deadlock",
            "succeeded",
            DiarizationApiResult.Output(listOf(DiarizationApiResult.Turn("SPEAKER_00", 0.0, 3.0))),
        )

        commitBehind(
            transactionManager,
            held = { noteRepository.findByIdForUpdate(noteId) },
            blocked = { handler.receive(response, "{}", DiarizationJob.ORIGIN_WEBHOOK) },
            beforeCommit = { noteRepository.delete(requireNotNull(noteRepository.findById(noteId))) },
        )

        assertThat(noteRepository.findById(noteId)).isNull()
        assertThat(jobs.findByNoteId(noteId)).isNull()
    }
}
