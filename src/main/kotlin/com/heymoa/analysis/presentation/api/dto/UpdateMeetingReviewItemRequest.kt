package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.heymoa.analysis.application.dto.ReviewTextChange
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.domain.MeetingReviewRejectReason
import com.heymoa.common.domain.reject
import jakarta.validation.constraints.Min

class UpdateMeetingReviewItemRequest(
    @field:Min(1) val expectedReviewVersion: Long,
    @field:Min(1) val expectedItemRevision: Long,
    @param:JsonSetter(nulls = Nulls.FAIL) val content: String? = null,
    @param:JsonSetter(nulls = Nulls.FAIL) val included: Boolean? = null,
) {
    private var assignee: ReviewTextChange? = null
    private var due: ReviewTextChange? = null

    init {
        reject(MeetingReviewRejectReason.CONTENT_BLANK to (content?.isBlank() == true)) {
            MeetingReviewInvalidException(it)
        }
    }

    /** 생략은 유지, null 은 해제, 공백은 거절. Jackson 은 생략과 null 을 못 가르므로 setter 로 받는다. */
    @JsonSetter("assigneeText")
    fun setAssignee(value: String?) {
        reject(MeetingReviewRejectReason.ASSIGNEE_BLANK to (value?.isBlank() == true)) {
            MeetingReviewInvalidException(it)
        }
        assignee = ReviewTextChange(value)
    }

    @JsonSetter("dueText")
    fun setDue(value: String?) {
        reject(MeetingReviewRejectReason.DUE_BLANK to (value?.isBlank() == true)) { MeetingReviewInvalidException(it) }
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
