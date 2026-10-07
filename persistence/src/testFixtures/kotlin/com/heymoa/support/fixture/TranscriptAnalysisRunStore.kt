package com.heymoa.support.fixture

import com.heymoa.proposal.domain.TranscriptAnalysisRun
import com.heymoa.proposal.infra.persistence.TranscriptAnalysisRunJpaRepository
import org.springframework.stereotype.Component

/**
 * 테스트 확인 코드가 분석 run 을 읽는 자리다(APP-985). run 모델은 JPA 를 모르므로 Spring Data 저장소를 직접 부르지 않고
 * 영속 저장소의 엔티티를 모델로 옮겨 돌려준다 — 포트(`TranscriptAnalysisRunRepository`)에 없는 목록 조회만 여기 있다.
 */
@Component
class TranscriptAnalysisRunStore(private val runJpaRepository: TranscriptAnalysisRunJpaRepository) {
    fun findAll(): List<TranscriptAnalysisRun> = runJpaRepository.findAll().map { it.toDomain() }

    fun findById(id: String): TranscriptAnalysisRun? = runJpaRepository.findById(id).map { it.toDomain() }.orElse(null)
}
