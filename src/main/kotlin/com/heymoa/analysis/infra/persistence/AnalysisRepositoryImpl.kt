package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisRepository
import com.heymoa.analysis.domain.Analysis
import org.springframework.stereotype.Repository
import java.util.*

@Repository
class AnalysisRepositoryImpl(private val analysisJpaRepository: AnalysisJpaRepository) : AnalysisRepository {
    override fun save(analysis: Analysis): Analysis = analysisJpaRepository.save(analysis)

    override fun findById(id: Long): Analysis? = analysisJpaRepository.findById(id).orElse(null)

    override fun findByPublicId(publicId: UUID): Analysis? = analysisJpaRepository.findByPublicId(publicId)
}
