package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

/**
 * [name] 은 이 워크스페이스에서 보이는 이름(표시 이름, 없으면 계정 이름)입니다. 화면은 대개 이것만 씁니다.
 * [displayName] 은 워크스페이스가 정한 이름 그 자체라 비어 있을 수 있고, [accountName] 은 구글이 준 계정 이름입니다.
 */
data class WorkspaceMemberProjection(
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
    val role: WorkspaceMemberRole,
    val joinedAt: Instant,
    val displayName: String? = null,
    val accountName: String = name,
)
