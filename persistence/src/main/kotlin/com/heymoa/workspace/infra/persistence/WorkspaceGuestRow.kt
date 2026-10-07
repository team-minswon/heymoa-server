package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.dto.WorkspaceGuestProjection
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [WorkspaceGuestProjection] 으로 나간다. */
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
