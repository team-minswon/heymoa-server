package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import org.springframework.stereotype.Repository

@Repository
class TranscriptSegmentRepositoryImpl(private val transcriptSegmentJpaRepository: TranscriptSegmentJpaRepository) :
    TranscriptSegmentRepository {
    override fun save(segment: TranscriptSegment): TranscriptSegment = transcriptSegmentJpaRepository.save(segment)

    override fun existsByIdAndNoteId(id: String, noteId: String): Boolean =
        transcriptSegmentJpaRepository.existsByIdAndNoteId(id, noteId)

    override fun nextSequence(noteId: String): Long = transcriptSegmentJpaRepository.maxSequence(noteId) + 1

    override fun maxEndedAtMs(transcriptionSessionId: String): Long? =
        transcriptSegmentJpaRepository.maxEndedAtMs(transcriptionSessionId)

    override fun findLatest(transcriptionSessionId: String, untilMs: Long?): TranscriptSegment? = if (untilMs == null) {
        transcriptSegmentJpaRepository.findFirstByTranscriptionSessionIdOrderByEndedAtMsDesc(transcriptionSessionId)
    } else {
        transcriptSegmentJpaRepository
            .findFirstByTranscriptionSessionIdAndEndedAtMsLessThanEqualOrderByEndedAtMsDesc(
                transcriptionSessionId,
                untilMs,
            )
    }

    override fun findOverlapping(
        noteId: String,
        transcriptionSessionId: String,
        fromMs: Long,
        toMs: Long,
    ): List<TranscriptSegment> =
        transcriptSegmentJpaRepository.findOverlapping(noteId, transcriptionSessionId, fromMs, toMs)

    override fun findAllByNoteIdOrderByStartedAtMs(noteId: String): List<TranscriptSegment> =
        transcriptSegmentJpaRepository.findAllByNoteIdOrderByStartedAtMs(noteId)

    override fun findByNoteIdAndId(noteId: String, id: String): TranscriptSegment? =
        transcriptSegmentJpaRepository.findByNoteIdAndId(noteId, id)

    override fun findByNoteIdAndIdForUpdate(noteId: String, id: String): TranscriptSegment? =
        transcriptSegmentJpaRepository.findByNoteIdAndIdForUpdate(noteId, id)
}
