package com.heymoa.support.fixture

import com.heymoa.transcription.application.TranscriptGapRepository
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.infra.persistence.TranscriptGapJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

@Component
class TranscriptGapStore(
    private val gapRepository: TranscriptGapRepository,
    private val gapJpaRepository: TranscriptGapJpaRepository,
) {
    fun saveAndFlush(gap: TranscriptGap): TranscriptGap = requireNotNull(gapRepository.save(gap)) {
        "세션이 없습니다: ${gap.transcriptionSessionId}"
    }.also { gapJpaRepository.flush() }

    fun findById(id: String): Optional<TranscriptGap> = gapJpaRepository.findById(id).map { it.toDomain() }

    fun findAll(): List<TranscriptGap> = gapJpaRepository.findAll().map { it.toDomain() }
}
