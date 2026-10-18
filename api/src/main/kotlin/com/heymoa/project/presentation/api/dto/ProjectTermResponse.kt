package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectTermResult

data class ProjectTermResponse(val termId: String, val term: String, val inWorkspace: Boolean) {
    companion object {
        fun from(result: ProjectTermResult) = ProjectTermResponse(result.termId, result.term, result.inWorkspace)
    }
}
