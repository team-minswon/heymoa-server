package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.presentation.api.dto.AnalysisCallbackRequest
import com.heymoa.analysis.presentation.api.dto.AnalysisFailedCallback
import com.heymoa.analysis.presentation.api.dto.AnalysisSucceededCallback
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class PersistAnalysisResultService(private val analysisJobRepository: AnalysisJobRepository) {
    @Transactional
    operator fun invoke(analysisId: String, request: AnalysisCallbackRequest) {
        val job = analysisJobRepository.findByIdForUpdate(analysisId) ?: throw AnalysisJobNotFoundException()
        when (request) {
            is AnalysisSucceededCallback -> job.markSucceeded(request.overview, request.actionItems, request.insights)
            is AnalysisFailedCallback -> job.markFailed(request.error.code, request.error.message)
        }
    }
}
