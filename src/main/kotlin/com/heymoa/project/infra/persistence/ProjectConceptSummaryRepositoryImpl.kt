package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectConceptSummaryRepository
import com.heymoa.project.domain.ProjectConceptSummary
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

interface ProjectConceptSummaryJpaRepository : JpaRepository<ProjectConceptSummary, String>

@Repository
class ProjectConceptSummaryRepositoryImpl(private val jpa: ProjectConceptSummaryJpaRepository) :
    ProjectConceptSummaryRepository {
    override fun findByProjectId(projectId: String): ProjectConceptSummary? = jpa.findByIdOrNull(projectId)
    override fun save(summary: ProjectConceptSummary): ProjectConceptSummary = jpa.save(summary)
}
