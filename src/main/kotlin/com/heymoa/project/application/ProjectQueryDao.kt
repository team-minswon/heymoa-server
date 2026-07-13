package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectProjection

interface ProjectQueryDao {
    fun findAllByWorkspaceId(workspaceId: String): List<ProjectProjection>

    fun findByWorkspaceIdAndProjectId(workspaceId: String, projectId: String): ProjectProjection?
}
