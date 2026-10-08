package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.domain.Project
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class ProjectRepositoryImpl(private val projectJpaRepository: ProjectJpaRepository) : ProjectRepository {
    /** id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값을 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다. */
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
        projectJpaRepository.findByIdOrNull(requireNotNull(project.id))?.let(projectJpaRepository::delete)
    }
}
