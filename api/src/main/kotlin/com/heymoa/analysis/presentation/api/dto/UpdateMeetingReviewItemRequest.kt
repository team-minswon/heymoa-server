package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.heymoa.analysis.application.dto.AssigneeChange
import com.heymoa.analysis.application.dto.DecisionChange
import com.heymoa.analysis.application.dto.DueChange
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.analysis.domain.ReviewTaskChange
import com.heymoa.shared.domain.KnowledgeTaskStatus
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import java.time.LocalDate

class UpdateMeetingReviewItemRequest(
    @field:Min(1) val expectedReviewVersion: Long,
    @field:Min(1) val expectedItemRevision: Long,
    @param:JsonSetter(nulls = Nulls.FAIL) val content: String? = null,
    @param:JsonSetter(nulls = Nulls.FAIL) val included: Boolean? = null,
    @param:JsonSetter(nulls = Nulls.FAIL) val projectSelected: Boolean? = null,
    @param:JsonSetter(nulls = Nulls.FAIL) val decisions: List<@Valid DecisionRequest> = emptyList(),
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

    /** Jackson 코틀린 모듈은 `[null]` 원소를 통과시키므로 원소 null 도 여기서 막는다. */
    @JsonIgnore
    @AssertTrue(message = "같은 대상을 두 번 고를 수 없습니다.")
    @Suppress("SENSELESS_COMPARISON")
    fun isDecisionTargetsDistinct() =
        decisions.all { it != null } && decisions.distinctBy { it.targetId }.size == decisions.size

    fun toCommand(noteId: String) = UpdateMeetingReviewItemCommand(
        expectedReviewVersion,
        expectedItemRevision,
        content,
        included,
        if (assigneeGiven) AssigneeChange(assignee?.toAssignee(noteId)) else null,
        if (dueGiven) DueChange(due) else null,
        decisions.map { DecisionChange(it.targetId, it.decision, it.taskChange?.toChange(noteId)) },
        projectSelected,
    )

    /** 분석 제안 하나에 대한 선택. 대체 제안은 대상 노드 ID, 할 일 변경 제안은 대상 할 일 ID 로 가리킨다. null 이면 지운다. */
    data class DecisionRequest(
        val targetId: String,
        @param:JsonProperty(required = true) val decision: MeetingSuggestionDecision?,
        @field:Valid val taskChange: TaskChangeRequest? = null,
    ) {
        @JsonIgnore
        @AssertTrue(message = "APPLY에는 업무 변경 초안이 필요하며 초안은 APPLY·KEEP에서만 받습니다.")
        fun isTaskChangeAllowed() = (decision != MeetingSuggestionDecision.APPLY || taskChange != null) &&
            (
                taskChange == null ||
                    decision in setOf(MeetingSuggestionDecision.APPLY, MeetingSuggestionDecision.KEEP)
                )
    }

    data class TaskChangeRequest(
        @field:Min(1) val expectedRevision: Long,
        val status: KnowledgeTaskStatus? = null,
        @field:Valid val assignee: AssigneeValueRequest? = null,
        val due: DueValueRequest? = null,
    ) {
        fun toChange(noteId: String) = ReviewTaskChange(
            expectedRevision,
            status,
            assignee?.let { ReviewTaskChange.AssigneeValue(it.value?.toAssignee(noteId)) },
            due?.let { ReviewTaskChange.DueValue(it.value) },
        )
    }

    data class AssigneeValueRequest(@param:JsonProperty(required = true) val value: AssigneeRequest?) {
        @JsonIgnore
        @AssertTrue(message = "사람 담당은 id, 회의 라벨 담당은 label만 가집니다.")
        fun isShapeValid() = value?.isShapeValid() != false
    }

    data class DueValueRequest(@param:JsonProperty(required = true) val value: LocalDate?)
}
