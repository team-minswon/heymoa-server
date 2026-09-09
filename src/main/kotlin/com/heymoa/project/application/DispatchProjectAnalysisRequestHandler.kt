package com.heymoa.project.application

import com.heymoa.analysis.infra.ai.HeymoaAiApi
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.project.application.exception.ProjectNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.client.RestClientException

@Component
class DispatchProjectAnalysisRequestHandler(
    private val requests: ProjectAnalysisRequestRepository,
    private val api: HeymoaAiApi,
    private val record: RecordProjectAnalysisResponseHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    operator fun invoke(requestId: String) {
        val body = requests.findById(requestId)?.requestBody ?: throw ProjectNotFoundException()
        val response = try {
            api.createProjectAnalysis(body)
        } catch (error: RestClientException) {
            log.warn("프로젝트 분석 전송 실패: analysisRequestId={}, reason={}", requestId, error.javaClass.simpleName)
            throw ProjectKnowledgeUnavailableException()
        }
        record(requestId, response.execution())
    }
}
