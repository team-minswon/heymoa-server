package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.heymoa.common.presentation.api.validation.Tsid
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min

data class MeetingApprovalRequest(
    @field:Tsid val requestId: String,
    val reviewId: String,
    @field:Min(1) val reviewRevision: Long,
    @param:JsonSetter(nulls = Nulls.FAIL)
    @field:AssertTrue(message = "{heymoa.approval.modeChanged}")
    val projectSelectionConfirmed: Boolean = false,
) {
    fun toCommand(requestedBy: String, noteId: String, body: String) =
        ApproveMeetingReviewCommand(requestedBy, noteId, requestId, reviewId, reviewRevision, body)
}
