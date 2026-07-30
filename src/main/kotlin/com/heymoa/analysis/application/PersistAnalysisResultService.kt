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
                // 성공과 같은 INFO다. AI가 코드로 알려 준 확정 FAILED는 되돌릴 것이 없는 도메인
                // 상태 전이이고, rule logging의 WARN 칸은 "되돌릴 수 있는 이상"이다. 레벨이
                // 같아야 outcome= 라벨로 성공/실패 비율을 뽑을 수 있다.
                log.info(
                    "분석 결과 저장: analysisId={}, noteId={}, outcome=FAILED, errorCode={}",
                    analysisId,
                    job.noteId,
                    request.error.code,
                )
            }
        }
    }
}
