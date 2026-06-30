package com.realillust.analysis.infra.persistence

import com.realillust.analysis.application.AnalysisRepository
import com.realillust.analysis.domain.Analysis
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class AnalysisRepositoryImpl(private val analysisJpaRepository: AnalysisJpaRepository) : AnalysisRepository {
    override fun save(analysis: Analysis): Analysis = analysisJpaRepository.save(analysis)

    override fun findById(id: Long): Analysis? = analysisJpaRepository.findById(id).orElse(null)

    override fun findByPublicId(publicId: UUID): Analysis? = analysisJpaRepository.findByPublicId(publicId)
}
