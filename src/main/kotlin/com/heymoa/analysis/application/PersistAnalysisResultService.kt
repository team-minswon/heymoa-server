package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.presentation.api.dto.AnalysisCallbackRequest
import com.heymoa.analysis.presentation.api.dto.AnalysisFailedCallback
import com.heymoa.analysis.presentation.api.dto.AnalysisSucceededCallback
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class PersistAnalysisResultService(private val analysisJobRepository: AnalysisJobRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(analysisId: String, request: AnalysisCallbackRequest) {
        val job = analysisJobRepository.findByIdForUpdate(analysisId) ?: throw AnalysisJobNotFoundException()
        when (request) {
            is AnalysisSucceededCallback -> {
                job.markSucceeded(request.overview, request.actionItems, request.insights)
                log.info("분석 결과 저장: analysisId={}, noteId={}, outcome=SUCCEEDED", analysisId, job.noteId)
            }

            is AnalysisFailedCallback -> {
                job.markFailed(request.error.code, request.error.message)
                // 분석이 실패한 것은 예상된 결과다 — AI가 코드로 알려 준 것이라 스택이 없다.
                log.warn(
                    "분석 결과 저장: analysisId={}, noteId={}, outcome=FAILED, errorCode={}",
                    analysisId,
                    job.noteId,
                    request.error.code,
                )
            }
        }
    }
}
