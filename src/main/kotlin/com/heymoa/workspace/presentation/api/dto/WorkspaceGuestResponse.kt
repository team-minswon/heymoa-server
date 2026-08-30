package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.WorkspaceGuestProjection
import java.time.Instant

/**
 * 워크스페이스의 임시 참여자.
 *
 * [noteCount]는 **지우기 전에 무엇을 잃는지** 보여주는 값입니다. 삭제하면 그 회의들의 참여
 * 기록과 화자 연결이 함께 사라집니다.
 */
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
