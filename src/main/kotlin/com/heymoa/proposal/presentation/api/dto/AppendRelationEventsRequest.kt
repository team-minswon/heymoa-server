package com.heymoa.proposal.presentation.api.dto

import com.heymoa.common.presentation.api.validation.Tsid
import com.heymoa.proposal.application.dto.AppendRelationEventsCommand
import jakarta.validation.Valid
import jakarta.validation.constraints.NotEmpty

/** 판정 바퀴 하나입니다. [cycleKey] 가 멱등 키입니다. */
data class AppendRelationEventsRequest(
    @field:Tsid val cycleKey: String,
    @field:NotEmpty @field:Valid val events: List<RelationEventRequest>,
) {
    fun toCommand(noteId: String) = AppendRelationEventsCommand(noteId, cycleKey, events.map { it.toDraft() })
}
