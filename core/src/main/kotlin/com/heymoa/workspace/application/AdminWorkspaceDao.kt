package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.AdminWorkspaceMemberProjection
import com.heymoa.workspace.application.dto.AdminWorkspaceProjection
import java.time.Instant

interface AdminWorkspaceDao {
    fun findPage(afterCreatedAt: Instant?, afterId: String?, limit: Int): List<AdminWorkspaceProjection>

    fun findMembers(workspaceIds: Collection<String>): List<AdminWorkspaceMemberProjection>
}
