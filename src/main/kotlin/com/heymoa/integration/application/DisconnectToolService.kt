package com.heymoa.integration.application

import com.heymoa.integration.application.exception.IntegrationNotFoundException
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class DisconnectToolService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val repository: ToolConnectionRepository,
) {
    @Transactional
    operator fun invoke(workspaceId: String, userId: String, provider: ToolProvider) {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        if (!repository.deleteByWorkspaceIdAndProvider(workspaceId, provider)) {
            throw IntegrationNotFoundException("$provider 연동이 존재하지 않습니다.")
        }
    }
}
