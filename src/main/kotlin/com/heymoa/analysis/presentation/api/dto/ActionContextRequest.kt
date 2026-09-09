package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.ActionContextQuery
import io.hypersistence.tsid.TSID
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min

data class ActionContextRequest(
    val requestedBy: TSID,
    val workspaceId: TSID,
    val projectId: TSID,
    @field:Min(1) val revision: Long,
    @field:Min(0) @field:Max(MAX_SURROUNDING) val surroundingSegments: Int = 2,
    @field:Min(1) @field:Max(MAX_SEGMENTS) val maxSegments: Int = 40,
    @field:Min(1) @field:Max(MAX_CHARACTERS) val maxCharacters: Int = 20_000,
) {
    fun toQuery(noteId: TSID, itemId: TSID) = ActionContextQuery(
        requestedBy.toString(), workspaceId.toString(), projectId.toString(), noteId.toString(), itemId.toString(),
        revision, surroundingSegments, maxSegments, maxCharacters,
    )

    companion object {
        const val MAX_SURROUNDING = 20L
        const val MAX_SEGMENTS = 100L
        const val MAX_CHARACTERS = 100_000L
    }
}
