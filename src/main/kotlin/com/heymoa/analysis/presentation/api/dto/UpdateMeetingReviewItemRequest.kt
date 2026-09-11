package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.heymoa.analysis.application.dto.AssigneeChange
import com.heymoa.analysis.application.dto.DueChange
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import java.time.LocalDate

class UpdateMeetingReviewItemRequest(
    @field:Min(1) val expectedReviewVersion: Long,
    @field:Min(1) val expectedItemRevision: Long,
    @param:JsonSetter(nulls = Nulls.FAIL) val content: String? = null,
    @param:JsonSetter(nulls = Nulls.FAIL) val included: Boolean? = null,
) {
    private var assigneeGiven = false
    private var assignee: AssigneeRequest? = null
    private var dueGiven = false
    private var due: LocalDate? = null

    /** 생략은 유지, null 은 해제. Jackson 은 생략과 null 을 못 가르므로 setter 로 받는다. */
    @JsonSetter("assignee")
    fun setAssignee(value: AssigneeRequest?) {
        assigneeGiven = true
        assignee = value
    }

    @JsonSetter("due")
    fun setDue(value: LocalDate?) {
        dueGiven = true
        due = value
    }

    @JsonIgnore
    @AssertTrue(message = "내용은 비울 수 없습니다.")
    fun isContentPresentOrAbsent() = content?.isBlank() != true

    @JsonIgnore
    @AssertTrue(message = "사람 담당은 id, 회의 라벨 담당은 label 만 가집니다.")
    fun isAssigneeShapeValid() = assignee?.isShapeValid() != false

    fun toCommand(noteId: String) = UpdateMeetingReviewItemCommand(
        expectedReviewVersion,
        expectedItemRevision,
        content,
        included,
        if (assigneeGiven) AssigneeChange(assignee?.toAssignee(noteId)) else null,
        if (dueGiven) DueChange(due) else null,
    )
}
