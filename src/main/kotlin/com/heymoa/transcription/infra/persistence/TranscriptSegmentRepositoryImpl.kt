package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import org.springframework.stereotype.Repository

@Repository
class TranscriptSegmentRepositoryImpl(private val transcriptSegmentJpaRepository: TranscriptSegmentJpaRepository) :
    TranscriptSegmentRepository {
    override fun save(segment: TranscriptSegment): TranscriptSegment = transcriptSegmentJpaRepository.save(segment)

    override fun nextSequence(noteId: String): Long = transcriptSegmentJpaRepository.maxSequence(noteId) + 1

    override fun findAllByNoteIdOrderByStartedAtMs(noteId: String): List<TranscriptSegment> =
        transcriptSegmentJpaRepository.findAllByNoteIdOrderByStartedAtMs(noteId)

    override fun findByNoteIdAndId(noteId: String, id: String): TranscriptSegment? =
        transcriptSegmentJpaRepository.findByNoteIdAndId(noteId, id)

    override fun findByNoteIdAndIdForUpdate(noteId: String, id: String): TranscriptSegment? =
        transcriptSegmentJpaRepository.findByNoteIdAndIdForUpdate(noteId, id)
}
