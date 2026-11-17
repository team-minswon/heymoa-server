package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceTerm

interface WorkspaceTermRepository {
    fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceTerm>

    fun findByWorkspaceIdAndKey(workspaceId: String, key: String): WorkspaceTerm?

    fun countByWorkspaceId(workspaceId: String): Int

    fun save(term: WorkspaceTerm): WorkspaceTerm

    fun deleteByIdAndWorkspaceId(id: String, workspaceId: String)
}
