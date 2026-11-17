package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.dto.WorkspaceGuestProjection
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class WorkspaceGuestRow @QueryProjection constructor(
    val guestId: String,
    val displayName: String,
    val noteCount: Long,
    val createdAt: Instant,
) {
    fun toProjection(): WorkspaceGuestProjection = WorkspaceGuestProjection(
        guestId = guestId,
        displayName = displayName,
        noteCount = noteCount,
        createdAt = createdAt,
    )
}
