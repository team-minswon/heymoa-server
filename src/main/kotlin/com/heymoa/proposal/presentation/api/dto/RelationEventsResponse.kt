package com.heymoa.proposal.presentation.api.dto

import com.heymoa.proposal.application.dto.RelationEventPage
import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventType

/** [nextSince] 가 있으면 그 값을 `since` 로 주어 다음 쪽을 읽습니다. 비어 있으면 마지막 쪽입니다. */
data class RelationEventsResponse(val events: List<Event>, val nextSince: Long?) {
    data class Event(
        val sequence: Long,
        val type: RelationEventType,
        val actor: RelationEventActor,
        val source: RelationEndpointResponse,
        val target: RelationEndpointResponse,
        val kind: String,
        val definitionVersion: Long,
        val label: String,
        val reason: String?,
        val origin: Origin?,
    )

    data class Origin(val source: RelationEndpointResponse, val target: RelationEndpointResponse, val kind: String)

    companion object {
        fun from(page: RelationEventPage) = RelationEventsResponse(page.events.map(::event), page.nextSince)

        private fun event(event: RelationEvent) = Event(
            event.sequence,
            event.type,
            event.actor,
            RelationEndpointResponse.from(event.source),
            RelationEndpointResponse.from(event.target),
            event.kind,
            event.definitionVersion,
            event.label,
            event.reason,
            event.origin?.let {
                Origin(RelationEndpointResponse.from(it.source), RelationEndpointResponse.from(it.target), it.kind)
            },
        )
    }
}
