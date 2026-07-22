package com.heymoa.integration.application

import com.heymoa.integration.application.dto.ToolConnectionStatusResult
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetToolConnectionsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val queryDao: ToolConnectionQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String, userId: String): List<ToolConnectionStatusResult> {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        val connectedByProvider = queryDao.findStatusesByWorkspaceId(workspaceId).associateBy { it.provider }
        return ToolProvider.entries.map { provider ->
            val status = connectedByProvider[provider]
            ToolConnectionStatusResult(
                provider = provider,
                connected = status != null,
                connectedBy = status?.connectedBy,
                connectedAt = status?.connectedAt,
            )
        }
    }
}
