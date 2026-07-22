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

    /**
     * 잠금이 없거나 만료됐을 때만 획득한다. 보유자가 본인이어도 만료 전이면 거부한다 —
     * 본인 중복 전송을 허용해 연장하면, 먼저 시작한 스트림이 끝나며 실행 중인 두 번째
     * 스트림의 잠금까지 해제해 제3자가 진입할 수 있다(같은 chatId에 두 스트림 동시 기록).
     */
    fun acquireLock(userId: String, now: Instant, ttlSeconds: Long) {
        if (isLockedAt(now)) {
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
