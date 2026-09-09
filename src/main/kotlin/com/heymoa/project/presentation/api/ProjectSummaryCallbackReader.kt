package com.heymoa.project.presentation.api

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.cfg.CoercionAction
import com.fasterxml.jackson.databind.cfg.CoercionInputShape
import com.fasterxml.jackson.databind.type.LogicalType
import com.heymoa.project.application.dto.ReceiveProjectSummaryCommand
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.presentation.api.dto.ProjectSummaryCallbackRequest
import org.springframework.stereotype.Component

@Component
class ProjectSummaryCallbackReader(mapper: ObjectMapper) {
    private val reader = mapper.copy().apply {
        coercionConfigFor(LogicalType.Textual)
            .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail)
        coercionConfigFor(LogicalType.Integer).setCoercion(CoercionInputShape.String, CoercionAction.Fail)
    }
        .readerFor(ProjectSummaryCallbackRequest::class.java)
        .with(
            DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
            DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
            DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
            DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS,
        )
        .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT)

    fun read(body: String): ReceiveProjectSummaryCommand {
        val callback = try {
            reader.readValue<ProjectSummaryCallbackRequest>(body)
        } catch (error: JsonProcessingException) {
            throw ProjectAnalysisResultInvalidException()
        }
        return callback.toCommand(body)
    }
}
