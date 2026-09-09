package com.heymoa.project.infra.ai

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.project.application.dto.ProjectComparisonApprovalResult
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Component

@Component
class ProjectComparisonApprovalReader(mapper: ObjectMapper) {
    private val reader = mapper.readerFor(Completion::class.java)
        .with(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)

    fun read(body: String): ProjectComparisonApprovalResult? {
        val completion = try {
            reader.readValue<Completion>(body)
        } catch (_: JsonProcessingException) {
            throw ProjectKnowledgeUnavailableException()
        }
        return when (completion.outcome) {
            Outcome.FAILED -> null

            Outcome.SUCCEEDED -> ProjectComparisonApprovalResult(
                completion.runId,
                completion.inputVersion,
                requireNotNull(completion.resultVersion),
            )
        }
    }

    private enum class Outcome { SUCCEEDED, FAILED }
    private enum class Status { TERMINAL }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Completion(
        val runId: String,
        val inputVersion: String,
        val status: Status,
        val outcome: Outcome,
        @param:JsonProperty(required = true) val resultVersion: String?,
        @param:JsonProperty(required = true) val result: JsonNode?,
        @param:JsonProperty(required = true) val error: JsonNode?,
    ) {
        init {
            val validOutcome = when (outcome) {
                Outcome.SUCCEEDED -> resultVersion != null && TSID.isValid(resultVersion) &&
                    result?.isObject == true && error?.isNull != false

                Outcome.FAILED -> resultVersion == null && result?.isNull != false && error?.isObject == true
            }
            if (!TSID.isValid(runId) || inputVersion.isBlank() || !validOutcome) {
                throw ProjectKnowledgeUnavailableException()
            }
        }
    }
}
