package com.heymoa.project.presentation.api

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.infra.ai.heymoaAiReader
import com.heymoa.common.domain.reject
import com.heymoa.common.presentation.api.validation.check
import com.heymoa.project.application.dto.ReceiveProjectSummaryCommand
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.application.exception.projectRejectReasons
import com.heymoa.project.domain.ProjectAnalysisOutcome
import com.heymoa.project.domain.ProjectAnalysisRejectReason
import com.heymoa.project.domain.ProjectAnalysisRunStatus
import com.heymoa.project.domain.ProjectSummaryCompletion
import com.heymoa.project.infra.ai.ProjectAnalysisResponseReader
import com.heymoa.project.infra.ai.dto.ProjectAnalysisReceiptPayload
import com.heymoa.project.presentation.api.dto.ProjectSummaryResultRequest
import jakarta.validation.Validator
import org.springframework.stereotype.Component

/** 개념 요약 종결 callback 을 읽습니다. 영수증은 [ProjectAnalysisResponseReader] 가, 결과 본문은 결과 DTO 의 validator 규칙이 봅니다. */
@Component
class ProjectAnalysisCallbackReader(
    mapper: ObjectMapper,
    private val receipts: ProjectAnalysisResponseReader,
    private val validator: Validator,
) {
    private val summaries = mapper.heymoaAiReader(ProjectSummaryResultRequest::class.java)

    fun read(body: String): ReceiveProjectSummaryCommand {
        val payload = receipts.payload(body)
        reject(
            ProjectAnalysisRejectReason.NOT_TERMINAL to (payload.status != ProjectAnalysisRunStatus.TERMINAL),
            ProjectAnalysisRejectReason.RESULT_MISSING to
                (payload.outcome == ProjectAnalysisOutcome.SUCCEEDED && payload.resultNode() == null),
        ) { ProjectAnalysisResultInvalidException(it) }
        return ReceiveProjectSummaryCommand(payload.execution(), completion(payload), body)
    }

    private fun completion(payload: ProjectAnalysisReceiptPayload): ProjectSummaryCompletion = when (payload.outcome) {
        ProjectAnalysisOutcome.SUCCEEDED -> ProjectSummaryCompletion.Succeeded(
            requireNotNull(payload.resultVersion),
            result(requireNotNull(payload.resultNode())).toContent(),
        )

        ProjectAnalysisOutcome.FAILED -> ProjectSummaryCompletion.Failed(requireNotNull(payload.error).code)

        ProjectAnalysisOutcome.PENDING ->
            throw ProjectAnalysisResultInvalidException(ProjectAnalysisRejectReason.NOT_TERMINAL)
    }

    private fun result(node: JsonNode): ProjectSummaryResultRequest {
        val request = try {
            summaries.readValue<ProjectSummaryResultRequest>(node)
        } catch (_: JsonProcessingException) {
            throw ProjectAnalysisResultInvalidException(ProjectAnalysisRejectReason.FORMAT_INVALID)
        }
        validator.check(request) { ProjectAnalysisResultInvalidException(projectRejectReasons(it)) }
        return request
    }
}
