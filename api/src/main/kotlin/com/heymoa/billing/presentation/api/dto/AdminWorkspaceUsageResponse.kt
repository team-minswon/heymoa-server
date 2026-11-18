package com.heymoa.billing.presentation.api.dto

import com.heymoa.billing.application.dto.AdminWorkspaceUsageItem
import com.heymoa.billing.application.dto.AdminWorkspaceUsagePage
import com.heymoa.workspace.application.dto.AdminWorkspaceMemberProjection
import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

data class AdminWorkspaceMemberResponse(
    val userId: String,
    val name: String,
    val email: String,
    val role: WorkspaceMemberRole,
    val joinedAt: Instant,
) {
    companion object {
        fun from(member: AdminWorkspaceMemberProjection) = AdminWorkspaceMemberResponse(
            userId = member.userId,
            name = member.name,
            email = member.email,
            role = member.role,
            joinedAt = member.joinedAt,
        )
    }
}

data class AdminWorkspaceUsageResponse(
    val workspaceId: String,
    val name: String,
    val createdAt: Instant,
    val usage: RecordingUsageResponse,
    val members: List<AdminWorkspaceMemberResponse>,
) {
    companion object {
        fun from(item: AdminWorkspaceUsageItem) = AdminWorkspaceUsageResponse(
            workspaceId = item.workspace.workspaceId,
            name = item.workspace.name,
            createdAt = item.workspace.createdAt,
            usage = RecordingUsageResponse.from(item.usage),
            members = item.members.map(AdminWorkspaceMemberResponse::from),
        )
    }
}

data class AdminWorkspaceUsageListResponse(
    val workspaces: List<AdminWorkspaceUsageResponse>,
    val hasMore: Boolean,
    val nextCreatedAt: Instant?,
    val nextId: String?,
) {
    companion object {
        fun from(page: AdminWorkspaceUsagePage): AdminWorkspaceUsageListResponse {
            val last = page.items.lastOrNull()?.workspace?.takeIf { page.hasMore }
            return AdminWorkspaceUsageListResponse(
                page.items.map(AdminWorkspaceUsageResponse::from),
                page.hasMore,
                last?.createdAt,
                last?.workspaceId,
            )
        }
    }
}
