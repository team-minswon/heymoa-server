package com.heymoa.support.fixture

import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

@Component
class TranscriptSegmentStore(
    private val segmentRepository: TranscriptSegmentRepository,
    private val segmentJpaRepository: TranscriptSegmentJpaRepository,
) {
    fun save(segment: TranscriptSegment): TranscriptSegment = segmentRepository.save(segment)

    fun saveAndFlush(segment: TranscriptSegment): TranscriptSegment =
        segmentRepository.save(segment).also { segmentJpaRepository.flush() }

    fun findById(id: String): Optional<TranscriptSegment> = segmentJpaRepository.findById(id).map { it.toDomain() }

    fun existsById(id: String): Boolean = segmentJpaRepository.existsById(id)

    fun findAll(): List<TranscriptSegment> = segmentJpaRepository.findAll().map { it.toDomain() }

    fun count(): Long = segmentJpaRepository.count()
}
