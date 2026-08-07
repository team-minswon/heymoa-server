package com.heymoa.transcription.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "transcription_sessions")
class TranscriptionSession private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
    @Column(nullable = false)
    val readyExpiresAt: Instant,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: TranscriptionSessionStatus = TranscriptionSessionStatus.READY
        protected set

    @Column
    var startedAt: Instant? = null
        protected set

    @Column
    var endedAt: Instant? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    var endReason: TranscriptionSessionEndReason? = null
        protected set

    init {
        require(noteId.length == 13) { "노트 ID는 13자리여야 합니다." }
    }

    /** READY인 채로 [readyExpiresAt]에 도달했는지. 만료 시각 정각은 이미 만료다. */
    fun isReadyExpired(now: Instant): Boolean =
        status == TranscriptionSessionStatus.READY && !readyExpiresAt.isAfter(now)

    fun activate(now: Instant) {
        require(status == TranscriptionSessionStatus.READY) { "READY 세션만 시작할 수 있습니다." }
        require(!isReadyExpired(now)) { "만료된 세션은 시작할 수 없습니다." }
        status = TranscriptionSessionStatus.ACTIVE
        startedAt = now
    }

    fun complete(now: Instant) {
        require(status == TranscriptionSessionStatus.ACTIVE) { "ACTIVE 세션만 완료할 수 있습니다." }
        status = TranscriptionSessionStatus.COMPLETED
        endedAt = now
        endReason = null
    }

    fun interrupt(reason: TranscriptionSessionEndReason, now: Instant) {
        require(status == TranscriptionSessionStatus.READY || status == TranscriptionSessionStatus.ACTIVE) {
            "진행 가능한 세션만 중단할 수 있습니다."
        }
        status = TranscriptionSessionStatus.INTERRUPTED
        endedAt = now
        endReason = reason
    }

    companion object {
        fun create(noteId: String, readyExpiresAt: Instant): TranscriptionSession =
            TranscriptionSession(noteId, readyExpiresAt)
    }
}
