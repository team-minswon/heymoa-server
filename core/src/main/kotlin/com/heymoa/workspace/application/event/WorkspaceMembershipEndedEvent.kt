package com.heymoa.workspace.application.event

data class WorkspaceMembershipEndedEvent(val workspaceId: String, val userId: String, val cause: Cause) {
    enum class Cause {
        LEAVE,
        REMOVE,

        WORKSPACE_DELETED,

        WITHDRAW,
    }
}
