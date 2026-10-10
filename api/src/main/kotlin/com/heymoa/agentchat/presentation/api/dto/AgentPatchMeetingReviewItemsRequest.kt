package com.heymoa.agentchat.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.analysis.presentation.api.dto.PatchMeetingReviewItemRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue

/**
 * 에이전트의 한 노트 검토 항목 일괄 수정입니다. 항목마다 [PatchMeetingReviewItemRequest] 와 같은 모양으로 바꾼 필드와
 * 바뀌기 전 값을 보냅니다. 전부 반영하거나 전부 안 합니다. 한 항목은 한 번만 옵니다 — 두 번 오면 뒤의 `before` 가
 * 앞 항목이 바꾼 값과 비교돼 `overwritten` 이 틀어집니다.
 */
data class AgentPatchMeetingReviewItemsRequest(@field:Valid @field:AgentBatchItems val items: List<Item>) {
    @JsonIgnore
    @AssertTrue(message = "같은 검토 항목을 두 번 보낼 수 없습니다.")
    fun isItemIdsUnique() = items.map { it.itemId }.toSet().size == items.size

    fun toCommands(userId: String, noteId: String) = items.map { it.changes.toCommand(userId, noteId, it.itemId) }

    data class Item(val itemId: String, @field:Valid val changes: PatchMeetingReviewItemRequest)
}
