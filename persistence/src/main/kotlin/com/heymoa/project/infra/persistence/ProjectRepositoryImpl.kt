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

    /**
     * 노트를 지운 뒤에도 프로젝트에 남은 확정 검토본(승인 노드)은 승인 기록을 NO ACTION 으로 가리킨다. 프로젝트 CASCADE 가 승인 기록을
     * 지우기 전에 먼저 지운다(PRO-69). 나머지 프로젝트 지식은 FK CASCADE 다.
     */
    override fun delete(project: Project) {
        val id = requireNotNull(project.id)
        entityManager.createNativeQuery(
            "DELETE FROM meeting_reviews r USING meeting_approvals a WHERE r.approval_id = a.id AND a.project_id = :id",
        ).setParameter("id", id).executeUpdate()
        projectJpaRepository.findByIdOrNull(id)?.let(projectJpaRepository::delete)
    }
}
