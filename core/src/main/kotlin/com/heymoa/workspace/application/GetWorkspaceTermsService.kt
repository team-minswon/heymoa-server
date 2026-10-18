package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceTermResult
import com.heymoa.workspace.application.dto.WorkspaceTermsResult
import com.heymoa.workspace.domain.WorkspaceTerm
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWorkspaceTermsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceTermRepository: WorkspaceTermRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String): WorkspaceTermsResult {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        val terms = workspaceTermRepository.findAllByWorkspaceId(workspaceId).map(WorkspaceTermResult::from)
        return WorkspaceTermsResult(terms, WorkspaceTerm.MAX_COUNT)
    }
}
