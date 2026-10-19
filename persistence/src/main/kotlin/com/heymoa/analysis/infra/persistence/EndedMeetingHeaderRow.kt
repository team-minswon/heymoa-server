package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.dto.EndedMeetingHeader
import com.heymoa.analysis.application.dto.RelationsCallbackSelection
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class EndedMeetingHeaderRow @QueryProjection constructor(
    val noteId: String,
    val title: String,
    val startedAt: Instant,
) {
    fun toProjection() = EndedMeetingHeader(noteId, title, startedAt)
}

data class RelationsCallbackSelectionRow @QueryProjection constructor(
    val requestId: String,
    val createdAt: Instant,
    val body: String,
) {
    fun toProjection() = RelationsCallbackSelection(requestId, createdAt, body)
}
