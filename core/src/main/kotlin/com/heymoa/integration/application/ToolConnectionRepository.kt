package com.heymoa.integration.application

import com.heymoa.integration.domain.ToolConnection
import com.heymoa.shared.domain.ToolProvider

interface ToolConnectionRepository {
    fun save(connection: ToolConnection): ToolConnection

    fun findByWorkspaceIdAndProvider(workspaceId: String, provider: ToolProvider): ToolConnection?

    fun findByWorkspaceIdAndProviderForUpdate(workspaceId: String, provider: ToolProvider): ToolConnection?

    fun deleteByWorkspaceIdAndProvider(workspaceId: String, provider: ToolProvider): Boolean

    fun deleteByWorkspaceIdAndConnectedByUserId(workspaceId: String, connectedByUserId: String): List<ToolProvider>
}
