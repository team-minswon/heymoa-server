package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectTermRepository
import com.heymoa.project.domain.ProjectTerm
import org.springframework.stereotype.Repository

@Repository
class ProjectTermRepositoryImpl(private val jpaRepository: ProjectTermJpaRepository) : ProjectTermRepository {
    override fun findAllByProjectId(projectId: String): List<ProjectTerm> =
        jpaRepository.findAllByProjectIdOrderByIdAsc(projectId).map { it.toDomain() }

    override fun findByProjectIdAndKey(projectId: String, key: String): ProjectTerm? =
        jpaRepository.findByProjectIdAndNormalizedTerm(projectId, key)?.toDomain()

    override fun countByProjectId(projectId: String): Int = jpaRepository.countByProjectId(projectId)

    override fun save(term: ProjectTerm): ProjectTerm = jpaRepository.save(ProjectTermEntity.from(term)).toDomain()

    override fun deleteByIdAndProjectId(id: String, projectId: String) =
        jpaRepository.deleteByIdAndProjectId(id, projectId)
}
