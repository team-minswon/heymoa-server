package com.heymoa.project.application

import com.heymoa.analysis.infra.ai.HeymoaAiApi
import com.heymoa.common.application.exception.AiResultInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.infra.ai.ProjectAnalysisResponseReader
import io.github.resilience4j.circuitbreaker.CallNotPermittedException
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
    private val responses: ProjectAnalysisResponseReader,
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
        } catch (error: CallNotPermittedException) {
            // **`CallNotPermittedException` 은 `RestClientException` 의 하위가 아닙니다** -- 둘은
            // 남남인 계층이라 위 catch 가 못 잡습니다. 안 잡으면 **상대가 가장 아플 때** 예외
            // 계약이 바뀌어, 평소엔 503 으로 나가던 것이 그 순간만 500 으로 샙니다.
            log.warn("프로젝트 분석 전송 차단: analysisRequestId={}, target={}", requestId, error.causingCircuitBreakerName)
            throw ProjectKnowledgeUnavailableException()
        }
        val execution = try {
            responses.read(requestId, response)
        } catch (error: AiResultInvalidException) {
            // 접수 응답이 영수증 규칙을 못 지키면 AI 쪽 결함이라 요청자에게는 외부 실패로 답합니다.
            log.warn(
                "프로젝트 분석 접수 응답 거절: analysisRequestId={}, rules={}, fields={}",
                requestId,
                error.rules,
                error.fields,
            )
            throw ProjectKnowledgeUnavailableException()
        }
        record(requestId, execution)
    }
}
