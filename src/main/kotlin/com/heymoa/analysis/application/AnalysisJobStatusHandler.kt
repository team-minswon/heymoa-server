package com.heymoa.analysis.application

import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class AnalysisJobStatusHandler(private val analysisJobRepository: AnalysisJobRepository) {
    @Transactional
    fun markRunning(analysisId: String) {
        analysisJobRepository.findByIdForUpdate(analysisId)?.markRunning()
    }
}
