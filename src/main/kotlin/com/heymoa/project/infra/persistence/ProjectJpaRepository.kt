package com.heymoa.project.infra.persistence

import com.heymoa.project.domain.Project
import org.springframework.data.jpa.repository.JpaRepository

interface ProjectJpaRepository : JpaRepository<Project, String> {
    fun findByIdAndWorkspaceId(id: String, workspaceId: String): Project?
}
