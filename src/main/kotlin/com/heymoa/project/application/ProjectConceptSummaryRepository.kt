package com.heymoa.project.application

import com.heymoa.project.domain.ProjectConceptSummary

interface ProjectConceptSummaryRepository {
    fun findByProjectId(projectId: String): ProjectConceptSummary?
    fun save(summary: ProjectConceptSummary): ProjectConceptSummary
}
