package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class TranscriptSegmentRepositoryImpl(private val transcriptSegmentJpaRepository: TranscriptSegmentJpaRepository) :
    TranscriptSegmentRepository {
    override fun save(segment: TranscriptSegment): TranscriptSegment = transcriptSegmentJpaRepository.save(segment)

    override fun findById(id: String): TranscriptSegment? = transcriptSegmentJpaRepository.findByIdOrNull(id)
}
