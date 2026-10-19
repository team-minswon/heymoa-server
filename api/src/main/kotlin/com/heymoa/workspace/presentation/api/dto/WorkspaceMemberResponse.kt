package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

/**
 * [name] 은 이 워크스페이스에서 보이는 이름(표시 이름, 없으면 계정 이름)입니다. [displayName] 은 워크스페이스가 정한
 * 이름 그 자체(없으면 null), [accountName] 은 구글 계정 이름입니다(APP-1204).
 */
data class WorkspaceMemberResponse(
    val userId: String,
    val name: String,
    val displayName: String?,
    val accountName: String,
    val email: String,
    val image: String?,
    val role: WorkspaceMemberRole,
    val joinedAt: Instant,
) {
    companion object {
        fun from(projection: WorkspaceMemberProjection): WorkspaceMemberResponse = WorkspaceMemberResponse(
            userId = projection.userId,
            name = projection.name,
            displayName = projection.displayName,
            accountName = projection.accountName,
            email = projection.email,
            image = projection.image,
            role = projection.role,
            joinedAt = projection.joinedAt,
        )
    }
}

data class WorkspaceMemberListResponse(val members: List<WorkspaceMemberResponse>)
