package com.heymoa.workspace.application

import com.heymoa.workspace.domain.Workspace

interface WorkspaceRepository {
    fun findById(id: String): Workspace?
}
