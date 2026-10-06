package com.heymoa.project.presentation.api

import com.heymoa.common.application.exception.AiResultInvalidException
import com.heymoa.common.application.reject
import com.heymoa.common.infra.ai.heymoaAiReader
import com.heymoa.common.infra.ai.receivedAiResult
import com.heymoa.project.application.dto.ReceiveProjectSummaryCommand
import com.heymoa.project.domain.ProjectAnalysisOutcome
import com.heymoa.project.domain.ProjectAnalysisRejectReason
import com.heymoa.project.domain.ProjectAnalysisRunStatus
import com.heymoa.project.domain.ProjectSummaryCompletion
import com.heymoa.project.infra.ai.ProjectAnalysisResponseReader
import com.heymoa.project.infra.ai.dto.ProjectAnalysisReceiptPayload
import com.heymoa.project.presentation.api.dto.ProjectSummaryResultRequest
import jakarta.validation.Validator
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** 개념 요약 종결 callback 을 읽습니다. 영수증은 [ProjectAnalysisResponseReader] 가, 결과 본문은 결과 DTO 의 validator 규칙이 봅니다. */
@Component
class ProjectAnalysisCallbackReader(
    mapper: JsonMapper,
    private val receipts: ProjectAnalysisResponseReader,
    private val validator: Validator,
) {
    private val summaries = mapper.heymoaAiReader(ProjectSummaryResultRequest::class.java)

    fun read(analysisRequestId: String, body: String): ReceiveProjectSummaryCommand {
        val payload = receipts.payload(analysisRequestId, body)
        reject(
            ProjectAnalysisRejectReason.NOT_TERMINAL to (payload.status != ProjectAnalysisRunStatus.TERMINAL),
            ProjectAnalysisRejectReason.RESULT_MISSING to
                (payload.outcome == ProjectAnalysisOutcome.SUCCEEDED && payload.resultNode() == null),
        ) { AiResultInvalidException(analysisRequestId, rules = it) }
        return ReceiveProjectSummaryCommand(
            payload.execution(analysisRequestId),
            completion(analysisRequestId, payload),
            body,
        )
    }

    private fun completion(
        analysisRequestId: String,
        payload: ProjectAnalysisReceiptPayload,
    ): ProjectSummaryCompletion = when (payload.outcome) {
        ProjectAnalysisOutcome.SUCCEEDED -> ProjectSummaryCompletion.Succeeded(
            requireNotNull(payload.resultVersion),
            result(analysisRequestId, requireNotNull(payload.resultNode())).toContent(),
        )

        ProjectAnalysisOutcome.FAILED -> ProjectSummaryCompletion.Failed(requireNotNull(payload.error).code)

        ProjectAnalysisOutcome.PENDING ->
            throw AiResultInvalidException(
                analysisRequestId,
                rules = listOf(ProjectAnalysisRejectReason.NOT_TERMINAL),
            )
    }

    private fun result(analysisRequestId: String, node: JsonNode): ProjectSummaryResultRequest =
        receivedAiResult(analysisRequestId, validator, "result.") {
            summaries.readValue<ProjectSummaryResultRequest>(node)
        }
}
