package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.WorkspaceTermResult

data class WorkspaceTermResponse(val termId: String, val term: String) {
    companion object {
        fun from(result: WorkspaceTermResult) = WorkspaceTermResponse(result.termId, result.term)
    }
}
