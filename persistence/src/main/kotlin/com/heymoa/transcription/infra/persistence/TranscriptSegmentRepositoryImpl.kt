package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class TranscriptSegmentRepositoryImpl(private val transcriptSegmentJpaRepository: TranscriptSegmentJpaRepository) :
    TranscriptSegmentRepository {
    override fun save(segment: TranscriptSegment): TranscriptSegment {
        val entity = segment.id
            ?.let { id -> requireNotNull(transcriptSegmentJpaRepository.findByIdOrNull(id)) { "발화가 없습니다: id=$id" } }
            ?.also { it.reflect(segment) }
            ?: TranscriptSegmentEntity.from(segment)
        return transcriptSegmentJpaRepository.save(entity).toDomain()
    }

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
    }?.toDomain()

    override fun findOverlapping(
        noteId: String,
        transcriptionSessionId: String,
        fromMs: Long,
        toMs: Long,
    ): List<TranscriptSegment> =
        transcriptSegmentJpaRepository.findOverlapping(noteId, transcriptionSessionId, fromMs, toMs).map {
            it.toDomain()
        }

    override fun findAllByNoteIdOrderByStartedAtMs(noteId: String): List<TranscriptSegment> =
        transcriptSegmentJpaRepository.findAllByNoteIdOrderByStartedAtMs(noteId).map { it.toDomain() }

    override fun findByNoteIdAndId(noteId: String, id: String): TranscriptSegment? =
        transcriptSegmentJpaRepository.findByNoteIdAndId(noteId, id)?.toDomain()

    override fun findAllByNoteIdAndIdIn(noteId: String, ids: Collection<String>): List<TranscriptSegment> =
        if (ids.isEmpty()) {
            emptyList()
        } else {
            transcriptSegmentJpaRepository.findAllByNoteIdAndIdIn(noteId, ids).map {
                it.toDomain()
            }
        }

    override fun findAllByNoteIdAndSequenceIn(noteId: String, sequences: Collection<Long>): List<TranscriptSegment> =
        if (sequences.isEmpty()) {
            emptyList()
        } else {
            transcriptSegmentJpaRepository.findAllByNoteIdAndSequenceIn(noteId, sequences).map { it.toDomain() }
        }

    override fun findByNoteIdAndIdForUpdate(noteId: String, id: String): TranscriptSegment? =
        transcriptSegmentJpaRepository.findByNoteIdAndIdForUpdate(noteId, id)?.toDomain()
}
