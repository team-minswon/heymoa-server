package com.heymoa.transcription.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/**
 * 녹음 세션의 JPA 매핑이다. 임대·펜싱·핸드오버 규칙은 도메인 모델 [TranscriptionSession] 이 갖고, 여기는 열과 영속 의미만 안다.
 *
 * `insertable = false, updatable = false` 인 열(캡처 원점·핸드오버)은 [reflect] 가 쓰지 않는다. 쓰는 것은
 * `TranscriptionSessionJpaRepository` 의 조건부 네이티브 UPDATE 뿐이고, 모델은 [toDomain] 으로 읽기만 한다.
 */
@Entity
@Table(name = "transcription_sessions")
class TranscriptionSessionEntity private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
    @Column(length = 13)
    val startedByUserId: String?,
    @Column(nullable = false)
    val readyExpiresAt: Instant,
) : AuditableJpaEntity() {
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

    @Column
    var noteOffsetMs: Long? = null
        protected set

    @Column
    var anchorAt: Instant? = null
        protected set

    @Column
    var sampleRate: Int? = null
        protected set

    @Column
    var channelCount: Int? = null
        protected set

    @Column
    var audioSamples: Long? = null
        protected set

    @Column
    var captureSpanSamples: Long? = null
        protected set

    @Column(insertable = false, updatable = false)
    var captureOriginSamples: Long? = null
        protected set

    @Column(insertable = false, updatable = false)
    var handoverFromEpoch: Int? = null
        protected set

    @Column(insertable = false, updatable = false)
    var handoverCutMs: Long? = null
        protected set

    @Column(insertable = false, updatable = false)
    var handoverTail: String? = null
        protected set

    @Column(insertable = false, updatable = false)
    var handoverCutAtEnd: Boolean? = null
        protected set

    @Column(insertable = false, updatable = false)
    var handoverToEpoch: Int? = null
        protected set

    @Column(insertable = false, updatable = false)
    var handoverHeardMs: Long? = null
        protected set

    @Column
    var finalChunkSeq: Int? = null
        protected set

    @Column(nullable = false)
    var ownerEpoch: Int = 0
        protected set

    @Column
    var leaseUntil: Instant? = null
        protected set

    @Column
    var lastChunkAt: Instant? = null
        protected set

    @Column(length = 64)
    var ownerClientId: String? = null
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. 캡처 원점·핸드오버 열은 옮기지 않는다(조건부 UPDATE 만 쓴다). */
    fun reflect(session: TranscriptionSession) {
        status = session.status
        startedAt = session.startedAt
        endedAt = session.endedAt
        endReason = session.endReason
        noteOffsetMs = session.noteOffsetMs
        anchorAt = session.anchorAt
        sampleRate = session.sampleRate
        channelCount = session.channelCount
        audioSamples = session.audioSamples
        captureSpanSamples = session.captureSpanSamples
        finalChunkSeq = session.finalChunkSeq
        ownerEpoch = session.ownerEpoch
        leaseUntil = session.leaseUntil
        lastChunkAt = session.lastChunkAt
        ownerClientId = session.ownerClientId
    }

    fun toDomain(): TranscriptionSession = TranscriptionSession.restore(
        id = requireNotNull(id) { "저장되지 않은 세션 엔티티는 도메인 모델로 옮길 수 없습니다" },
        noteId = noteId,
        startedByUserId = startedByUserId,
        readyExpiresAt = readyExpiresAt,
        status = status,
        startedAt = startedAt,
        endedAt = endedAt,
        endReason = endReason,
        noteOffsetMs = noteOffsetMs,
        anchorAt = anchorAt,
        sampleRate = sampleRate,
        channelCount = channelCount,
        audioSamples = audioSamples,
        captureSpanSamples = captureSpanSamples,
        finalChunkSeq = finalChunkSeq,
        ownerEpoch = ownerEpoch,
        leaseUntil = leaseUntil,
        lastChunkAt = lastChunkAt,
        ownerClientId = ownerClientId,
        captureOriginSamples = captureOriginSamples,
        handoverFromEpoch = handoverFromEpoch,
        handoverCutMs = handoverCutMs,
        handoverTail = handoverTail,
        handoverCutAtEnd = handoverCutAtEnd,
        handoverToEpoch = handoverToEpoch,
        handoverHeardMs = handoverHeardMs,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(session: TranscriptionSession): TranscriptionSessionEntity =
            TranscriptionSessionEntity(session.noteId, session.startedByUserId, session.readyExpiresAt)
                .also { it.reflect(session) }
    }
}
