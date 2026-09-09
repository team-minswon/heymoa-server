package com.heymoa.project.presentation.api

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.ObjectReader
import com.heymoa.analysis.infra.ai.heymoaAiReader
import com.heymoa.common.domain.reject
import com.heymoa.common.presentation.api.validation.check
import com.heymoa.project.application.dto.ReceiveProjectComparisonCommand
import com.heymoa.project.application.dto.ReceiveProjectSummaryCommand
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.application.exception.projectRejectReasons
import com.heymoa.project.domain.ProjectAnalysisOutcome
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRejectReason
import com.heymoa.project.domain.ProjectAnalysisRunStatus
import com.heymoa.project.domain.ProjectSummaryCompletion
import com.heymoa.project.infra.ai.ProjectAnalysisResponseReader
import com.heymoa.project.infra.ai.dto.ProjectAnalysisReceiptPayload
import com.heymoa.project.presentation.api.dto.ProjectComparisonResultRequest
import com.heymoa.project.presentation.api.dto.ProjectSummaryResultRequest
import jakarta.validation.Validator
import org.springframework.stereotype.Component

/** 종결 callback 을 읽습니다. 영수증은 [ProjectAnalysisResponseReader] 가, 결과 본문은 목적별 결과 DTO 의 validator 규칙이 봅니다. */
@Component
class ProjectAnalysisCallbackReader(
    mapper: ObjectMapper,
    private val receipts: ProjectAnalysisResponseReader,
    private val validator: Validator,
) {
    private val summaries = mapper.heymoaAiReader(ProjectSummaryResultRequest::class.java)
    private val comparisons = mapper.heymoaAiReader(ProjectComparisonResultRequest::class.java)

    fun read(body: String): Callback {
        val payload = receipts.payload(body)
        reject(
            ProjectAnalysisRejectReason.NOT_TERMINAL to (payload.status != ProjectAnalysisRunStatus.TERMINAL),
            ProjectAnalysisRejectReason.RESULT_MISSING to
                (payload.outcome == ProjectAnalysisOutcome.SUCCEEDED && payload.resultNode() == null),
        ) { ProjectAnalysisResultInvalidException(it) }
        val execution = payload.execution()
        return when (payload.purpose) {
            ProjectAnalysisPurpose.CONCEPT_SUMMARY ->
                Callback.Summary(ReceiveProjectSummaryCommand(execution, completion(payload), body))

            ProjectAnalysisPurpose.COMPARISON -> Callback.Comparison(
                ReceiveProjectComparisonCommand(
                    execution,
                    body,
                    payload.resultNode()?.let { result<ProjectComparisonResultRequest>(comparisons, it).claims() },
                ),
            )
        }
    }

    private fun completion(payload: ProjectAnalysisReceiptPayload): ProjectSummaryCompletion = when (payload.outcome) {
        ProjectAnalysisOutcome.SUCCEEDED -> ProjectSummaryCompletion.Succeeded(
            requireNotNull(payload.resultVersion),
            result<ProjectSummaryResultRequest>(summaries, requireNotNull(payload.resultNode())).toContent(),
        )

        ProjectAnalysisOutcome.FAILED -> ProjectSummaryCompletion.Failed(requireNotNull(payload.error).code)

        ProjectAnalysisOutcome.PENDING ->
            throw ProjectAnalysisResultInvalidException(ProjectAnalysisRejectReason.NOT_TERMINAL)
    }

    private inline fun <reified T : Any> result(reader: ObjectReader, node: JsonNode): T {
        val request = try {
            reader.readValue<T>(node)
        } catch (_: JsonProcessingException) {
            throw ProjectAnalysisResultInvalidException(ProjectAnalysisRejectReason.FORMAT_INVALID)
        }
        validator.check(request) { ProjectAnalysisResultInvalidException(projectRejectReasons(it)) }
        return request
    }

    sealed interface Callback {
        data class Summary(val command: ReceiveProjectSummaryCommand) : Callback
        data class Comparison(val command: ReceiveProjectComparisonCommand) : Callback
    }
}
