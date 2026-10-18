package com.heymoa.project.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface ProjectTermJpaRepository : JpaRepository<ProjectTermEntity, String> {
    fun findAllByProjectIdOrderByIdAsc(projectId: String): List<ProjectTermEntity>

    fun findByProjectIdAndNormalizedTerm(projectId: String, normalizedTerm: String): ProjectTermEntity?

    fun countByProjectId(projectId: String): Int

    fun deleteByIdAndProjectId(id: String, projectId: String)
}
