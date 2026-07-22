package com.heymoa.agentchat.domain

import com.heymoa.agentchat.application.exception.ChatLockedException
import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "note_shared_chats")
class NoteSharedChat private constructor(
    @Column(name = "note_id", length = 13, nullable = false)
    val noteId: String,
    @Column(name = "workspace_id", length = 13, nullable = false)
    val workspaceId: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(name = "locked_by_user_id", length = 13)
    var lockedByUserId: String? = null
        protected set

    @Column(name = "lock_expires_at")
    var lockExpiresAt: Instant? = null
        protected set

    init {
        require(noteId.length == 13) { "노트 ID는 13자리여야 합니다." }
        require(workspaceId.length == 13) { "워크스페이스 ID는 13자리여야 합니다." }
    }

    /** 잠금 없음/만료/본인 보유 → 획득(연장). 타인이 만료 전 보유 중이면 예외. */
    fun acquireLock(userId: String, now: Instant, ttlSeconds: Long) {
        if (isLockedAt(now) && lockedByUserId != userId) {
            throw ChatLockedException("다른 멤버가 입력 중입니다.")
        }
        lockedByUserId = userId
        lockExpiresAt = now.plusSeconds(ttlSeconds)
    }

    fun releaseLock() {
        lockedByUserId = null
        lockExpiresAt = null
    }

    fun isLockedAt(now: Instant): Boolean {
        val expiresAt = lockExpiresAt ?: return false
        return lockedByUserId != null && expiresAt.isAfter(now)
    }

    companion object {
        fun create(noteId: String, workspaceId: String): NoteSharedChat = NoteSharedChat(noteId, workspaceId)
    }
}
