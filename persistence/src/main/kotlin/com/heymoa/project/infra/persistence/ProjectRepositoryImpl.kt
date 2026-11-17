package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.domain.Project
import jakarta.persistence.EntityManager
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class ProjectRepositoryImpl(
    private val projectJpaRepository: ProjectJpaRepository,
    private val entityManager: EntityManager,
) : ProjectRepository {
    override fun save(project: Project): Project {
        val entity = project.id
            ?.let { id -> requireNotNull(projectJpaRepository.findByIdOrNull(id)) { "프로젝트가 없습니다: id=$id" } }
            ?.also { it.reflect(project) }
            ?: ProjectEntity.from(project)
        return projectJpaRepository.save(entity).toDomain()
    }

    override fun findById(id: String): Project? = projectJpaRepository.findByIdOrNull(id)?.toDomain()

    override fun findByIdAndWorkspaceId(id: String, workspaceId: String): Project? =
        projectJpaRepository.findByIdAndWorkspaceId(id, workspaceId)?.toDomain()

    override fun findByIdAndWorkspaceIdForUpdate(id: String, workspaceId: String): Project? =
        projectJpaRepository.findByIdAndWorkspaceIdForUpdate(id, workspaceId)?.toDomain()

    override fun delete(project: Project) {
        val id = requireNotNull(project.id)
        entityManager.createNativeQuery(
            "DELETE FROM meeting_reviews r USING meeting_approvals a WHERE r.approval_id = a.id AND a.project_id = :id",
        ).setParameter("id", id).executeUpdate()
        projectJpaRepository.findByIdOrNull(id)?.let(projectJpaRepository::delete)
    }
}
