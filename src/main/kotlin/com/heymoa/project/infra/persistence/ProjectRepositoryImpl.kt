package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.domain.Project
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class ProjectRepositoryImpl(private val projectJpaRepository: ProjectJpaRepository) : ProjectRepository {
    override fun save(project: Project): Project = projectJpaRepository.save(project)

    override fun findById(id: String): Project? = projectJpaRepository.findByIdOrNull(id)

    override fun findByIdAndWorkspaceId(id: String, workspaceId: String): Project? =
        projectJpaRepository.findByIdAndWorkspaceId(id, workspaceId)

    override fun findByIdAndWorkspaceIdForUpdate(id: String, workspaceId: String): Project? =
        projectJpaRepository.findByIdAndWorkspaceIdForUpdate(id, workspaceId)

    override fun delete(project: Project) = projectJpaRepository.delete(project)
}
