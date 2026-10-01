package com.heymoa.project.application

import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRequest

interface ProjectAnalysisRequestRepository {
    fun findProjectIdById(id: String): String?
    fun findById(id: String): ProjectAnalysisRequest?
    fun findLatestByProjectIdAndPurpose(projectId: String, purpose: ProjectAnalysisPurpose): ProjectAnalysisRequest?
    fun findByIdForUpdate(id: String): ProjectAnalysisRequest?
    fun matchesCallback(id: String, body: String): Boolean
    fun save(request: ProjectAnalysisRequest): ProjectAnalysisRequest
}
