package com.heymoa.billing.application.dto

import com.heymoa.workspace.application.dto.AdminWorkspaceMemberProjection
import com.heymoa.workspace.application.dto.AdminWorkspaceProjection

data class AdminWorkspaceUsageItem(
    val workspace: AdminWorkspaceProjection,
    val usage: RecordingUsageResult,
    val members: List<AdminWorkspaceMemberProjection>,
)

data class AdminWorkspaceUsagePage(val items: List<AdminWorkspaceUsageItem>, val hasMore: Boolean)
