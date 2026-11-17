package com.heymoa.workspace.application

import com.heymoa.workspace.domain.Workspace

interface WorkspaceRepository {
    fun save(workspace: Workspace): Workspace

    fun findById(id: String): Workspace?

    fun findByIdForUpdate(id: String): Workspace?
}
