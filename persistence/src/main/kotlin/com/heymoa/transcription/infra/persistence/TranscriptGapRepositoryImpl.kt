package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.TranscriptGapRepository
import com.heymoa.transcription.domain.TranscriptGap
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

@Repository
class TranscriptGapRepositoryImpl(private val transcriptGapJpaRepository: TranscriptGapJpaRepository) :
    TranscriptGapRepository {
    /** id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 늘어난 양 끝을 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다. */
    @Transactional
    override fun save(gap: TranscriptGap): TranscriptGap? {
        transcriptGapJpaRepository.lockSessionForKeyShare(gap.transcriptionSessionId) ?: return null
        val entity = gap.id
            ?.let { id -> requireNotNull(transcriptGapJpaRepository.findByIdOrNull(id)) { "공백이 없습니다: id=$id" } }
            ?.also { it.reflect(gap) }
            ?: TranscriptGapEntity.from(gap)
        return transcriptGapJpaRepository.save(entity).toDomain()
    }

    override fun findAllByNoteId(noteId: String): List<TranscriptGap> =
        transcriptGapJpaRepository.findAllByNoteId(noteId).map { it.toDomain() }
}
