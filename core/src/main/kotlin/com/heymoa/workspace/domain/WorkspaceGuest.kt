package com.heymoa.workspace.domain

import com.heymoa.shared.domain.singleLine
import java.time.Instant

class WorkspaceGuest private constructor(
    val id: String?,
    val workspaceId: String,
    displayName: String,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var displayName: String = displayName
        private set

    fun rename(displayName: String) {
        this.displayName = normalizeDisplayName(displayName)
    }

    companion object {
        const val MAX_DISPLAY_NAME_LENGTH = 100

        fun create(workspaceId: String, displayName: String): WorkspaceGuest =
            WorkspaceGuest(null, workspaceId, normalizeDisplayName(displayName), null, null)

        fun restore(id: String, workspaceId: String, displayName: String, createdAt: Instant, updatedAt: Instant) =
            WorkspaceGuest(id, workspaceId, displayName, createdAt, updatedAt)

        private fun normalizeDisplayName(value: String): String = singleLine(value).also {
            require(it.isNotEmpty() && it.length <= MAX_DISPLAY_NAME_LENGTH) {
                "임시 참여자 이름은 1~$MAX_DISPLAY_NAME_LENGTH 자여야 합니다."
            }
        }
    }
}
