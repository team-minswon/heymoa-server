package com.heymoa.workspace.domain

import java.time.Instant

/**
 * 워크스페이스 멤버십. 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `WorkspaceMemberEntity` 가 한다(APP-997).
 * 바꾼 뒤에는 서비스가 `save` 를 명시한다.
 */
class WorkspaceMember private constructor(
    val id: String?,
    val workspaceId: String,
    val userId: String,
    role: WorkspaceMemberRole,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var role: WorkspaceMemberRole = role
        private set

    /** 역할 변경의 유일한 입구. 마지막 ADMIN 판정은 행 사이의 조건이라 여기가 아니라 핸들러가 본다. */
    fun changeRole(role: WorkspaceMemberRole) {
        this.role = role
    }

    companion object {
        fun create(workspaceId: String, userId: String, role: WorkspaceMemberRole) =
            WorkspaceMember(null, workspaceId, userId, role, null, null)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            workspaceId: String,
            userId: String,
            role: WorkspaceMemberRole,
            createdAt: Instant,
            updatedAt: Instant,
        ) = WorkspaceMember(id, workspaceId, userId, role, createdAt, updatedAt)
    }
}
