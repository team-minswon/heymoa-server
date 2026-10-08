package com.heymoa.integration.application

import com.heymoa.integration.application.dto.ToolConnectionStatusProjection

interface ToolConnectionQueryDao {
    fun findStatusesByWorkspaceId(workspaceId: String): List<ToolConnectionStatusProjection>
}
