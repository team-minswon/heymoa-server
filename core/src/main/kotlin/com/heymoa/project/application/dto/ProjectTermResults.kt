package com.heymoa.project.application.dto

import com.heymoa.project.domain.ProjectTerm

data class AddProjectTermCommand(val userId: String, val workspaceId: String, val projectId: String, val term: String)

/** [inWorkspace] 는 워크스페이스 사전에도 같은 용어가 있다는 뜻이다. */
data class ProjectTermResult(val termId: String, val term: String, val inWorkspace: Boolean) {
    companion object {
        fun from(term: ProjectTerm, inWorkspace: Boolean) =
            ProjectTermResult(requireNotNull(term.id) { "저장된 용어 ID가 없습니다." }, term.term, inWorkspace)
    }
}

data class ProjectTermsResult(val terms: List<ProjectTermResult>, val limit: Int)

/** [created] 가 false 면 같은 용어가 이미 있어 그 항목을 돌려준 것이다. */
data class AddedProjectTerm(val term: ProjectTermResult, val created: Boolean)
