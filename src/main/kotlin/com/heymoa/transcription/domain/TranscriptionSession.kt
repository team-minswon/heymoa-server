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
    @Column(length = 100, nullable = false)
    val audioMimeType: String,
    @Column(nullable = false)
    val audioSampleRate: Int,
    @Column(nullable = false)
    val audioChannels: Int,
    @Column(nullable = false)
    val readyExpiresAt: Instant,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    final var status: TranscriptionSessionStatus = TranscriptionSessionStatus.READY
        private set

    @Column
    final var startedAt: Instant? = null
        private set

    @Column
    final var endedAt: Instant? = null
        private set

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    final var endReason: TranscriptionSessionEndReason? = null
        private set

    init {
        require(noteId.length == 13) { "노트 ID는 13자리여야 합니다." }
        require(audioMimeType.isNotBlank() && audioMimeType.length <= 100) {
            "오디오 MIME 타입은 1~100자여야 합니다."
        }
        require(audioSampleRate > 0) { "오디오 샘플 레이트는 양수여야 합니다." }
        require(audioChannels > 0) { "오디오 채널 수는 양수여야 합니다." }
    }

    fun activate(now: Instant) {
        require(status == TranscriptionSessionStatus.READY) { "READY 세션만 시작할 수 있습니다." }
        require(now.isBefore(readyExpiresAt)) { "만료된 세션은 시작할 수 없습니다." }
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
        fun create(
            noteId: String,
            audioMimeType: String,
            audioSampleRate: Int,
            audioChannels: Int,
            readyExpiresAt: Instant,
        ): TranscriptionSession = TranscriptionSession(
            noteId,
            audioMimeType.trim(),
            audioSampleRate,
            audioChannels,
            readyExpiresAt,
        )
    }
}
