package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectTermsResult

data class ProjectTermListResponse(val terms: List<ProjectTermResponse>, val limit: Int) {
    companion object {
        fun from(result: ProjectTermsResult) =
            ProjectTermListResponse(result.terms.map(ProjectTermResponse::from), result.limit)
    }
}
