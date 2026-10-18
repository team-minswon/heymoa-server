package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.AddedWorkspaceTerms

data class WorkspaceTermBatchResponse(
    val added: List<WorkspaceTermResponse>,
    val existing: List<WorkspaceTermResponse>,
    val rejected: List<RejectedTermResponse>,
) {
    companion object {
        fun from(result: AddedWorkspaceTerms) = WorkspaceTermBatchResponse(
            result.added.map(WorkspaceTermResponse::from),
            result.existing.map(WorkspaceTermResponse::from),
            result.rejected.map(RejectedTermResponse::from),
        )
    }
}
