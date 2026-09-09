package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.heymoa.analysis.application.dto.ReviewTextChange
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import jakarta.validation.constraints.Min

class UpdateMeetingReviewItemRequest(
    @field:Min(1) val expectedReviewVersion: Long,
    @field:Min(1) val expectedItemRevision: Long,
    @param:JsonSetter(nulls = Nulls.FAIL) val content: String? = null,
    @param:JsonSetter(nulls = Nulls.FAIL) val included: Boolean? = null,
) {
    private var assignee: ReviewTextChange? = null
    private var due: ReviewTextChange? = null

    @JsonSetter("assigneeText")
    fun setAssignee(value: String?) {
        assignee = ReviewTextChange(value)
    }

    @JsonSetter("dueText")
    fun setDue(value: String?) {
        due = ReviewTextChange(value)
    }

    fun toCommand() = UpdateMeetingReviewItemCommand(
        expectedReviewVersion,
        expectedItemRevision,
        content,
        included,
        assignee,
        due,
    )
}
