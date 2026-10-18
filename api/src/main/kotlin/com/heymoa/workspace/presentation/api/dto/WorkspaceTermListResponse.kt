package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.WorkspaceTermsResult

data class WorkspaceTermListResponse(val terms: List<WorkspaceTermResponse>, val limit: Int) {
    companion object {
        fun from(result: WorkspaceTermsResult) =
            WorkspaceTermListResponse(result.terms.map(WorkspaceTermResponse::from), result.limit)
    }
}
