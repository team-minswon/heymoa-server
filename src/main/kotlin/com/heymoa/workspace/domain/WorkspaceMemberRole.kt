package com.heymoa.workspace.domain

enum class WorkspaceMemberRole {
    OWNER,
    ADMIN,
    MEMBER,
    ;

    fun canManageWorkspace(): Boolean = this == OWNER || this == ADMIN
}
