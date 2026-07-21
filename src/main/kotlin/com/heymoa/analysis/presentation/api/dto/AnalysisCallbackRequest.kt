package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "status")
@JsonSubTypes(
    JsonSubTypes.Type(value = AnalysisSucceededCallback::class, name = "SUCCEEDED"),
    JsonSubTypes.Type(value = AnalysisFailedCallback::class, name = "FAILED"),
)
sealed interface AnalysisCallbackRequest

data class AnalysisSucceededCallback(val overview: String, val actionItems: String, val insights: String) :
    AnalysisCallbackRequest

data class AnalysisFailedCallback(val error: AnalysisErrorPayload) : AnalysisCallbackRequest

data class AnalysisErrorPayload(val code: String, val message: String)
