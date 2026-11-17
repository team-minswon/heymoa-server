package com.heymoa.support.fixture

import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import org.springframework.stereotype.Component

@Component
class ProjectStore(
    private val projectRepository: ProjectRepository,
    private val projectJpaRepository: ProjectJpaRepository,
) {
    fun save(project: Project): Project = projectRepository.save(project)

    fun saveAndFlush(project: Project): Project = projectRepository.save(project).also { projectJpaRepository.flush() }

    fun findById(id: String): Project? = projectRepository.findById(id)

    fun advanceApproval(projectId: String, workspaceId: String): Project = projectRepository.save(
        requireNotNull(projectRepository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId)).apply {
            advanceApproval()
        },
    )

    fun existsById(id: String): Boolean = projectJpaRepository.existsById(id)
}
