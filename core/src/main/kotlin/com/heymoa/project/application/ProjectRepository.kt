package com.heymoa.project.application

import com.heymoa.project.domain.Project

interface ProjectRepository {
    fun save(project: Project): Project

    fun findById(id: String): Project?

    fun findByIdAndWorkspaceId(id: String, workspaceId: String): Project?
    fun findByIdAndWorkspaceIdForUpdate(id: String, workspaceId: String): Project?

    fun delete(project: Project)
}
