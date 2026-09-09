package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.heymoa.analysis.application.dto.ReviewTextChange
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min

class UpdateMeetingReviewItemRequest(
    @field:Min(1) val expectedReviewVersion: Long,
    @field:Min(1) val expectedItemRevision: Long,
    @param:JsonSetter(nulls = Nulls.FAIL) val content: String? = null,
    @param:JsonSetter(nulls = Nulls.FAIL) val included: Boolean? = null,
) {
    private var assignee: ReviewTextChange? = null
    private var due: ReviewTextChange? = null

    /** 생략은 유지, null 은 해제. Jackson 은 생략과 null 을 못 가르므로 setter 로 받는다. 공백은 validator 가 거절한다. */
    @JsonSetter("assigneeText")
    fun setAssignee(value: String?) {
        assignee = ReviewTextChange(value)
    }

    @JsonSetter("dueText")
    fun setDue(value: String?) {
        due = ReviewTextChange(value)
    }

    @JsonIgnore
    @AssertTrue(message = "내용은 비울 수 없습니다.")
    fun isContentPresentOrAbsent() = content?.isBlank() != true

    @JsonIgnore
    @AssertTrue(message = "담당 원문은 비울 수 없습니다.")
    fun isAssigneePresentOrAbsent() = assignee?.value?.isBlank() != true

    @JsonIgnore
    @AssertTrue(message = "기한 원문은 비울 수 없습니다.")
    fun isDuePresentOrAbsent() = due?.value?.isBlank() != true

    fun toCommand() = UpdateMeetingReviewItemCommand(
        expectedReviewVersion,
        expectedItemRevision,
        content,
        included,
        assignee,
        due,
    )
}
