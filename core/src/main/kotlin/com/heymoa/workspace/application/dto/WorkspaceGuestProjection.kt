package com.heymoa.workspace.application.dto

import java.time.Instant

data class WorkspaceGuestProjection(
    val guestId: String,
    val displayName: String,
    val noteCount: Long,
    val createdAt: Instant,
)
