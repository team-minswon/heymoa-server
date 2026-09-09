package com.heymoa.project.presentation.api

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.project.application.dto.ReceiveProjectSummaryCommand
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.presentation.api.dto.ProjectSummaryCallbackRequest
import org.springframework.stereotype.Component

@Component
class ProjectSummaryCallbackReader(mapper: ObjectMapper) {
    private val reader = mapper.projectCallbackReader(ProjectSummaryCallbackRequest::class.java)

    fun read(body: String): ReceiveProjectSummaryCommand {
        val callback = try {
            reader.readValue<ProjectSummaryCallbackRequest>(body)
        } catch (error: JsonProcessingException) {
            throw ProjectAnalysisResultInvalidException()
        }
        return callback.toCommand(body)
    }
}
