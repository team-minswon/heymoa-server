package com.heymoa.support.fixture

import com.heymoa.proposal.domain.TranscriptAnalysisRun
import com.heymoa.proposal.infra.persistence.TranscriptAnalysisRunJpaRepository
import org.springframework.stereotype.Component

@Component
class TranscriptAnalysisRunStore(private val runJpaRepository: TranscriptAnalysisRunJpaRepository) {
    fun findAll(): List<TranscriptAnalysisRun> = runJpaRepository.findAll().map { it.toDomain() }

    fun findById(id: String): TranscriptAnalysisRun? = runJpaRepository.findById(id).map { it.toDomain() }.orElse(null)
}
