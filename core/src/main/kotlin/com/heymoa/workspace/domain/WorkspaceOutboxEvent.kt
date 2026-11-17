package com.heymoa.workspace.domain

enum class WorkspaceOutboxEvent {
    MEMBER_INVITED,

    WORKSPACE_DELETED,

    WORKSPACE_DELETED_MAIL_REQUESTED,

    WORKSPACE_ADMIN_TRANSFERRED_MAIL_REQUESTED,
}
