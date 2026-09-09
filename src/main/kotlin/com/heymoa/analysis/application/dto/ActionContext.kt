package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingReviewItem
import com.querydsl.core.annotations.QueryProjection

data class ActionContextQuery(
    val requestedBy: String,
    val workspaceId: String,
    val projectId: String,
    val noteId: String,
    val itemId: String,
    val revision: Long,
    val surroundingSegments: Int,
    val maxSegments: Int,
    val maxCharacters: Int,
)

data class ActionContext(
    val projectId: String,
    val noteId: String,
    val reviewId: String,
    val reviewRevision: Long,
    val item: MeetingReviewItem,
    val segments: List<ActionContextSegment>,
    val truncated: Boolean,
)

data class ActionContextSegment @QueryProjection constructor(
    val segmentId: String,
    val sequence: Long,
    val text: String,
    val speakerLabel: String?,
    val confirmed: Boolean,
    val participantId: String?,
    val participantNoteId: String?,
    val userId: String?,
    val name: String?,
)
