package com.heymoa.integration.application

import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider

interface ToolConnectionRepository {
    fun save(connection: ToolConnection): ToolConnection

    fun findByWorkspaceIdAndProvider(workspaceId: String, provider: ToolProvider): ToolConnection?

    fun findByWorkspaceIdAndProviderForUpdate(workspaceId: String, provider: ToolProvider): ToolConnection?

    fun deleteByWorkspaceIdAndProvider(workspaceId: String, provider: ToolProvider): Boolean

    /** 이 사람이 이 워크스페이스에 연결한 연동을 지우고 그 제공자들을 돌려준다. */
    fun deleteByWorkspaceIdAndConnectedByUserId(workspaceId: String, connectedByUserId: String): List<ToolProvider>
}
