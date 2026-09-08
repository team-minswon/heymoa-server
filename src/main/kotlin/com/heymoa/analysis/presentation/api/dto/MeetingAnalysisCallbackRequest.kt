package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.JsonNode
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern

@JsonInclude(JsonInclude.Include.ALWAYS)
data class MeetingAnalysisCallbackRequest(
    @field:Pattern(regexp = "^[0-9A-HJKMNP-TV-Z]{13}$") val requestId: String,
    @field:Pattern(regexp = "^[0-9A-HJKMNP-TV-Z]{13}$") val runId: String,
    @field:Pattern(regexp = "^[0-9A-HJKMNP-TV-Z]{13}$") val noteId: String,
    @field:Pattern(regexp = "^[0-9A-HJKMNP-TV-Z]{13}$") val projectId: String,
    @field:NotBlank val inputVersion: String,
    val previousRunId: String?,
    val status: String,
    val requestedRegions: List<String>,
    val regions: List<JsonNode>,
    val retainedResults: List<JsonNode>,
)
