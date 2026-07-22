package com.heymoa.agentchat.domain

import com.heymoa.agentchat.application.exception.ChatLockedException
import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.time.temporal.ChronoUnit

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
     * 획득 가능 여부 판정의 단일 출처 — 스트림을 열기 전 선검사도 이 판정을 그대로 쓴다.
     * 보유자가 본인이어도 만료 전이면 거부한다: 본인 중복 전송을 연장으로 허용하면 먼저 시작한
     * 스트림이 끝나며 실행 중인 두 번째 스트림의 잠금까지 해제해 제3자가 진입할 수 있다.
     */
    fun requireAcquirableAt(now: Instant) {
        if (isLockedAt(now)) {
            throw ChatLockedException("다른 멤버가 입력 중입니다.")
        }
    }

    fun acquireLock(userId: String, now: Instant, ttlSeconds: Long) {
        requireAcquirableAt(now)
        lockedByUserId = userId
        // 만료 시각이 곧 획득 세대 식별자다(releaseLockBy 참조). 저장·재조회로 값이 달라지지 않도록
        // 컬럼 정밀도(timestamp(6))에 맞춰 자른다.
        lockExpiresAt = now.plusSeconds(ttlSeconds).truncatedTo(ChronoUnit.MICROS)
    }

    /**
     * 자신이 획득한 세대일 때만 해제한다. 보유자만 대조하면, TTL을 넘겨 지속된 스트림이 끝날 때
     * 그 사이 같은 유저가 재획득한 새 잠금까지 지워 제3자가 실행 중인 스트림에 끼어들 수 있다.
     * 세대 식별자는 획득 시 계산된 만료 시각이다 — 재획득은 만료 이후에만 가능하므로 항상 커진다.
     */
    fun releaseLockBy(userId: String, acquiredExpiresAt: Instant) {
        if (lockedByUserId != userId || lockExpiresAt != acquiredExpiresAt) return
        releaseLock()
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
