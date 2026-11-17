package com.heymoa.agentchat.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.analysis.presentation.api.dto.PatchMeetingReviewItemRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue

data class AgentPatchMeetingReviewItemsRequest(@field:AgentBatchItems val items: List<@Valid Item>) {
    @JsonIgnore
    @AssertTrue(message = "{heymoa.review.duplicateItem}")
    fun isItemIdsUnique() = items.map { it.itemId }.toSet().size == items.size

    fun toCommands(userId: String, noteId: String) = items.map { it.changes.toCommand(userId, noteId, it.itemId) }

    data class Item(val itemId: String, @field:Valid val changes: PatchMeetingReviewItemRequest)
}
