package com.heymoa.project.presentation.api

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.project.application.dto.ReceiveProjectComparisonFailureCommand
import com.heymoa.project.application.dto.ReceiveProjectSummaryCommand
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.presentation.api.dto.ProjectComparisonFailureCallbackRequest
import org.springframework.stereotype.Component

@Component
class ProjectAnalysisCallbackReader(mapper: ObjectMapper, private val summaries: ProjectSummaryCallbackReader) {
    private val envelope = mapper.readerFor(JsonNode::class.java)
    private val failures = mapper.projectCallbackReader(ProjectComparisonFailureCallbackRequest::class.java)

    fun read(body: String): Callback = try {
        when (envelope.readValue<JsonNode>(body).path("purpose").textValue()) {
            ProjectAnalysisPurpose.CONCEPT_SUMMARY.name -> Callback.Summary(summaries.read(body))

            ProjectAnalysisPurpose.COMPARISON.name -> Callback.ComparisonFailure(
                failures.readValue<ProjectComparisonFailureCallbackRequest>(body).toCommand(body),
            )

            else -> throw ProjectAnalysisResultInvalidException()
        }
    } catch (error: JsonProcessingException) {
        throw ProjectAnalysisResultInvalidException()
    }

    sealed interface Callback {
        data class Summary(val command: ReceiveProjectSummaryCommand) : Callback
        data class ComparisonFailure(val command: ReceiveProjectComparisonFailureCommand) : Callback
    }
}
