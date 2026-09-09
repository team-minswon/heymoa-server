package com.heymoa.project.presentation.api

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.infra.ai.ProjectApprovalEffectsReader
import com.heymoa.project.presentation.api.dto.MeetingApprovalRequest
import org.springframework.stereotype.Component

@Component
class MeetingApprovalRequestReader(mapper: ObjectMapper, private val effects: ProjectApprovalEffectsReader) {
    private val strict = mapper.projectCallbackReader(MeetingApprovalRequest::class.java)
    private val tree = mapper.readerFor(JsonNode::class.java)

    fun read(requestedBy: String, noteId: String, body: String): ApproveMeetingReviewCommand {
        val request = try {
            strict.readValue<MeetingApprovalRequest>(body)
        } catch (_: JsonProcessingException) {
            throw ProjectAnalysisResultInvalidException()
        }
        return ApproveMeetingReviewCommand(
            request.basis(requestedBy, noteId),
            request.requestId,
            body,
            request.relations(),
            effects.readEffects(tree.readValue<JsonNode>(body)),
        )
    }
}
