package com.heymoa.workspace.application.dto

import com.heymoa.shared.domain.RejectedTerm
import com.heymoa.workspace.domain.WorkspaceTerm

data class AddWorkspaceTermCommand(val userId: String, val workspaceId: String, val term: String)

data class WorkspaceTermResult(val termId: String, val term: String) {
    companion object {
        fun from(term: WorkspaceTerm) = WorkspaceTermResult(requireNotNull(term.id) { "저장된 용어 ID가 없습니다." }, term.term)
    }
}

data class WorkspaceTermsResult(val terms: List<WorkspaceTermResult>, val limit: Int)

data class AddedWorkspaceTerm(val term: WorkspaceTermResult, val created: Boolean)

data class AddWorkspaceTermsCommand(val userId: String, val workspaceId: String, val terms: List<String>)

data class AddedWorkspaceTerms(
    val added: List<WorkspaceTermResult>,
    val existing: List<WorkspaceTermResult>,
    val rejected: List<RejectedTerm>,
)
