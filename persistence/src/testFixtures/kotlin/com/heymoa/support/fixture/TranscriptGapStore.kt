package com.heymoa.support.fixture

import com.heymoa.transcription.application.TranscriptGapRepository
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.infra.persistence.TranscriptGapJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

/**
 * 테스트 준비·확인 코드가 전사 공백을 저장하고 읽는 자리다(APP-954). 공백 모델은 JPA 를 모르므로 포트
 * (`TranscriptGapRepository`)를 거치고, 포트에 없는 조회만 영속 저장소를 쓴다. 저장은 저장된 모델을 돌려준다.
 */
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
