package com.heymoa.workspace.domain

import com.heymoa.shared.domain.singleLine
import java.time.Instant

class WorkspaceMember private constructor(
    val id: String?,
    val workspaceId: String,
    val userId: String,
    role: WorkspaceMemberRole,
    displayName: String?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var role: WorkspaceMemberRole = role
        private set

    var displayName: String? = displayName
        private set

    fun changeRole(role: WorkspaceMemberRole) {
        this.role = role
    }

    fun rename(displayName: String?) {
        this.displayName = displayName?.let(::singleLine)?.ifEmpty { null }?.also {
            require(it.length <= MAX_DISPLAY_NAME_LENGTH) { "멤버 표시 이름은 1~$MAX_DISPLAY_NAME_LENGTH 자여야 합니다." }
        }
    }

    companion object {
        const val MAX_DISPLAY_NAME_LENGTH = 30

        fun create(workspaceId: String, userId: String, role: WorkspaceMemberRole) =
            WorkspaceMember(null, workspaceId, userId, role, null, null, null)

        fun restore(
            id: String,
            workspaceId: String,
            userId: String,
            role: WorkspaceMemberRole,
            displayName: String?,
            createdAt: Instant,
            updatedAt: Instant,
        ) = WorkspaceMember(id, workspaceId, userId, role, displayName, createdAt, updatedAt)
    }
}
