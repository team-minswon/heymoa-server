package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.analysis.application.dto.AddMeetingReviewItemCommand
import com.heymoa.analysis.presentation.api.dto.AddMeetingReviewItemRequest.CitationRequest
import com.heymoa.shared.domain.ProposalKind
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank
import java.time.LocalDate

data class AgentAddMeetingReviewItemRequest(
    val kind: ProposalKind,
    @field:NotBlank val content: String,
    val citations: List<@Valid CitationRequest> = emptyList(),
    @field:Valid val assignee: AssigneeRequest? = null,
    val due: LocalDate? = null,
    val topicOrdinal: Int? = null,
) {
    @JsonIgnore
    @AssertTrue(message = "{heymoa.review.duplicateQuote}")
    fun isCitationsDistinct() = citations.map { it.segmentId }.distinct().size == citations.size

    fun toCommand(userId: String, noteId: String) = AddMeetingReviewItemCommand(
        userId,
        noteId,
        kind,
        content,
        citations.map { it.toCitation() },
        assignee?.toAssignee(noteId),
        due,
        topicOrdinal,
    )
}
