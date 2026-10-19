package com.heymoa.workspace.domain

import com.heymoa.shared.domain.singleLine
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
    displayName: String?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var role: WorkspaceMemberRole = role
        private set

    /**
     * 이 워크스페이스에서 보이는 이름(APP-1204). null 이면 계정 이름(`users.name`)이 보입니다.
     * 계정 이름은 구글이 정해 워크스페이스가 못 고치므로, 고칠 자리를 멤버십에 둡니다.
     */
    var displayName: String? = displayName
        private set

    /** 역할 변경의 유일한 입구. 마지막 ADMIN 판정은 행 사이의 조건이라 여기가 아니라 핸들러가 본다. */
    fun changeRole(role: WorkspaceMemberRole) {
        this.role = role
    }

    /** 비우면(null·공백만) 계정 이름으로 되돌립니다. 줄바꿈은 접고 앞뒤 공백을 지웁니다. */
    fun rename(displayName: String?) {
        this.displayName = displayName?.let(::singleLine)?.ifEmpty { null }?.also {
            require(it.length <= MAX_DISPLAY_NAME_LENGTH) { "멤버 표시 이름은 1~$MAX_DISPLAY_NAME_LENGTH 자여야 합니다." }
        }
    }

    companion object {
        /** 화자 이름·담당·AI 맥락에 그대로 실리는 사람 이름이라 문장이 들어갈 여지를 좁게 둡니다. */
        const val MAX_DISPLAY_NAME_LENGTH = 30

        fun create(workspaceId: String, userId: String, role: WorkspaceMemberRole) =
            WorkspaceMember(null, workspaceId, userId, role, null, null, null)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            workspaceId: String,
            userId: String,
            role: WorkspaceMemberRole,
            displayName: String?,
            createdAt: Instant,
            updatedAt: Instant,
        ) = WorkspaceMember(id, workspaceId, userId, role, displayName, createdAt, updatedAt)
    }
}
