package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceTerm

data class AddWorkspaceTermCommand(val userId: String, val workspaceId: String, val term: String)

data class WorkspaceTermResult(val termId: String, val term: String) {
    companion object {
        fun from(term: WorkspaceTerm) = WorkspaceTermResult(requireNotNull(term.id) { "저장된 용어 ID가 없습니다." }, term.term)
    }
}

data class WorkspaceTermsResult(val terms: List<WorkspaceTermResult>, val limit: Int)

/** [created] 가 false 면 같은 용어가 이미 있어 그 항목을 돌려준 것이다. */
data class AddedWorkspaceTerm(val term: WorkspaceTermResult, val created: Boolean)
