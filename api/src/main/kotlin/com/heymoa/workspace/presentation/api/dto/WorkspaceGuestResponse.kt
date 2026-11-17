package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.WorkspaceGuestProjection
import java.time.Instant

data class WorkspaceGuestResponse(
    val guestId: String,
    val displayName: String,
    val noteCount: Long,
    val createdAt: Instant,
) {
    companion object {
        fun from(projection: WorkspaceGuestProjection): WorkspaceGuestResponse = WorkspaceGuestResponse(
            projection.guestId,
            projection.displayName,
            projection.noteCount,
            projection.createdAt,
        )
    }
}
