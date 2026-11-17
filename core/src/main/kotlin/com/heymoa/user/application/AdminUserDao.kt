package com.heymoa.user.application

import com.heymoa.user.application.dto.AdminUserProjection
import java.time.Instant

interface AdminUserDao {
    fun findPage(
        testWorkspaceIds: Set<String>,
        afterCreatedAt: Instant?,
        afterUserId: String?,
        limit: Int,
    ): List<AdminUserProjection>
}
