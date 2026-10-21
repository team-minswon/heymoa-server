package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.analysis.application.dto.PatchMeetingReviewItemCommand
import com.heymoa.shared.application.FieldPatch
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank
import java.time.LocalDate

/**
 * 에이전트의 검토 항목 수정입니다. 판(`expectedReviewVersion`·`expectedItemRevision`)을 싣지 않고 승인 카드가 바꾼 필드만,
 * 카드에 보인 바뀌기 전 값(`before`)과 함께 보냅니다. 빠진 필드는 지금 값을 그대로 둡니다. 담당·기한은 `value: null` 이
 * 해제입니다. 값 검증은 [UpdateMeetingReviewItemRequest] 와 같고, 분석 제안의 선택(`decisions`)은 받지 않습니다.
 */
data class PatchMeetingReviewItemRequest(
    @field:Valid val content: Content? = null,
    val included: Included? = null,
    @field:Valid val assignee: Assignee? = null,
    val due: Due? = null,
) {
    @JsonIgnore
    @AssertTrue(message = "{heymoa.patch.empty}")
    fun isAnyFieldPresent() = listOfNotNull(content, included, assignee, due).isNotEmpty()

    fun toCommand(userId: String, noteId: String, itemId: String) = PatchMeetingReviewItemCommand(
        userId,
        noteId,
        itemId,
        content?.let { FieldPatch(::content.name, it.value, it.before) },
        included?.let { FieldPatch(::included.name, it.value, it.before) },
        assignee?.let { FieldPatch(::assignee.name, it.value?.toAssignee(noteId), it.before?.toAssignee(noteId)) },
        due?.let { FieldPatch(::due.name, it.value, it.before) },
    )

    data class Content(@field:NotBlank val value: String, val before: String)

    data class Included(val value: Boolean, val before: Boolean)

    /** 담당이 없던 카드면 `before` 가 null 입니다. 둘 다 생략할 수 없습니다 — 생략과 해제가 갈리지 않습니다. */
    data class Assignee(
        @field:Valid @param:JsonProperty(required = true) val value: AssigneeRequest?,
        @field:Valid @param:JsonProperty(required = true) val before: AssigneeRequest?,
    )

    data class Due(
        @param:JsonProperty(required = true) val value: LocalDate?,
        @param:JsonProperty(required = true) val before: LocalDate?,
    )
}
