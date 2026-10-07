package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.TranscriptGapRepository
import com.heymoa.transcription.domain.TranscriptGap
import org.springframework.stereotype.Repository

@Repository
class TranscriptGapRepositoryImpl(private val transcriptGapJpaRepository: TranscriptGapJpaRepository) :
    TranscriptGapRepository {
    override fun save(gap: TranscriptGap): TranscriptGap = transcriptGapJpaRepository.save(gap)

    override fun findAllByNoteId(noteId: String): List<TranscriptGap> =
        transcriptGapJpaRepository.findAllByNoteId(noteId)
}
