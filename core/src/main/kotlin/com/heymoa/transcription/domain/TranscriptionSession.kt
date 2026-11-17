package com.heymoa.transcription.domain

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import java.time.Duration
import java.time.Instant

class TranscriptionSession private constructor(
    val id: String?,
    val noteId: String,
    val startedByUserId: String?,
    val readyExpiresAt: Instant,
    status: TranscriptionSessionStatus,
    startedAt: Instant?,
    endedAt: Instant?,
    endReason: TranscriptionSessionEndReason?,
    noteOffsetMs: Long?,
    anchorAt: Instant?,
    sampleRate: Int?,
    channelCount: Int?,
    audioSamples: Long?,
    captureSpanSamples: Long?,
    finalChunkSeq: Int?,
    ownerEpoch: Int,
    leaseUntil: Instant?,
    lastChunkAt: Instant?,
    ownerClientId: String?,
    val captureOriginSamples: Long?,
    val handoverFromEpoch: Int?,
    val handoverCutMs: Long?,
    val handoverTail: String?,
    val handoverCutAtEnd: Boolean?,
    val handoverToEpoch: Int?,
    val handoverHeardMs: Long?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var status: TranscriptionSessionStatus = status
        private set

    var startedAt: Instant? = startedAt
        private set

    var endedAt: Instant? = endedAt
        private set

    var endReason: TranscriptionSessionEndReason? = endReason
        private set

    var noteOffsetMs: Long? = noteOffsetMs
        private set

    var anchorAt: Instant? = anchorAt
        private set

    /** 임의 레이트를 못 여는 기기가 있어 계약값과 다를 수 있습니다. */
    var sampleRate: Int? = sampleRate
        private set

    var channelCount: Int? = channelCount
        private set

    var audioSamples: Long? = audioSamples
        private set

    var captureSpanSamples: Long? = captureSpanSamples
        private set

    var finalChunkSeq: Int? = finalChunkSeq
        private set

    var ownerEpoch: Int = ownerEpoch
        private set

    var leaseUntil: Instant? = leaseUntil
        private set

    var lastChunkAt: Instant? = lastChunkAt
        private set

    var ownerClientId: String? = ownerClientId
        private set

    fun isReadyExpired(now: Instant): Boolean =
        status == TranscriptionSessionStatus.READY && !readyExpiresAt.isAfter(now)

    fun isAbandoned(now: Instant, window: Duration): Boolean = status == TranscriptionSessionStatus.ACTIVE &&
        lastAliveAt()?.isBefore(now.minus(window)) == true

    fun staleReason(now: Instant, window: Duration): TranscriptionSessionEndReason? = when {
        isReadyExpired(now) -> TranscriptionSessionEndReason.READY_TIMEOUT
        isAbandoned(now, window) -> TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT
        else -> null
    }

    private fun lastAliveAt(): Instant? = listOfNotNull(leaseUntil, lastChunkAt, startedAt).maxOrNull()

    fun heldByAnotherDevice(clientInstanceId: String?, now: Instant): Boolean = clientInstanceId != null &&
        ownerClientId != null &&
        ownerClientId != clientInstanceId &&
        leaseHeld(now)

    fun openedBy(clientInstanceId: String?): Boolean = clientInstanceId != null && ownerClientId == clientInstanceId

    fun leaseHeld(now: Instant): Boolean = leaseUntil?.isAfter(now) == true ||
        lastChunkAt?.plus(LEASE_TTL)?.isAfter(now) == true

    fun leaseAgeMs(now: Instant): Long? = leaseUntil?.let { Duration.between(it.minus(LEASE_TTL), now).toMillis() }

    fun isRecording(now: Instant): Boolean = when (status) {
        TranscriptionSessionStatus.READY -> !isReadyExpired(now)
        TranscriptionSessionStatus.ACTIVE -> leaseHeld(now)
        else -> false
    }

    fun acceptedHandover(): Boolean = handoverToEpoch == ownerEpoch

    fun attach(clientInstanceId: String?, now: Instant) {
        require(status == TranscriptionSessionStatus.ACTIVE) { "ACTIVE 세션에만 붙을 수 있습니다." }
        ownerEpoch++
        ownerClientId = clientInstanceId
        leaseUntil = now.plus(LEASE_TTL)
        lastChunkAt = now
    }

    fun activate(now: Instant, noteOffsetMs: Long, sampleRate: Int, channelCount: Int) {
        require(status == TranscriptionSessionStatus.READY) { "READY 세션만 시작할 수 있습니다." }
        require(!isReadyExpired(now)) { "만료된 세션은 시작할 수 없습니다." }
        require(noteOffsetMs >= 0) { "회의 축 원점은 음수일 수 없습니다." }
        require(sampleRate > 0) { "샘플레이트는 양수여야 합니다." }
        require(channelCount > 0) { "채널 수는 양수여야 합니다." }
        status = TranscriptionSessionStatus.ACTIVE
        startedAt = now
        this.noteOffsetMs = noteOffsetMs
        this.anchorAt = now
        this.sampleRate = sampleRate
        this.channelCount = channelCount
    }

    fun acceptsLateUtterance(): Boolean = status == TranscriptionSessionStatus.ACTIVE

    fun inLateUtteranceGrace(receivedAt: Instant, abandonAfter: Duration, grace: Duration): Boolean {
        val ended = endedAt ?: return false
        val closedByOwner = when (status) {
            TranscriptionSessionStatus.COMPLETED -> true

            TranscriptionSessionStatus.INTERRUPTED ->
                endReason == TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT &&
                    lastAliveAt()?.isBefore(ended.minus(abandonAfter)) == false

            else -> false
        }
        return closedByOwner && !ended.plus(grace).isBefore(receivedAt)
    }

    fun recordAudio(audioSamples: Long, captureSpanSamples: Long) {
        require(audioSamples >= 0) { "오디오 샘플 수는 음수일 수 없습니다." }
        require(captureSpanSamples >= audioSamples) { "캡처 길이는 오디오 샘플 수보다 작을 수 없습니다." }
        this.audioSamples = audioSamples
        this.captureSpanSamples = captureSpanSamples
    }

    fun recordedDurationMsAt(now: Instant): Long = axisSpan()?.endMs(now) ?: (noteOffsetMs ?: 0)

    fun axisSpan(captureSpanSamples: Long? = this.captureSpanSamples): MeetingAxis.SessionSpan? = startedAt?.let {
        MeetingAxis.SessionSpan(noteOffsetMs ?: 0, it, endedAt, captureSpanSamples, sampleRate, endReason, leaseUntil)
    }

    fun recordFinalChunkSeq(finalChunkSeq: Int) {
        this.finalChunkSeq = finalChunkSeq
    }

    fun complete(now: Instant) {
        require(status == TranscriptionSessionStatus.ACTIVE) { "ACTIVE 세션만 완료할 수 있습니다." }
        status = TranscriptionSessionStatus.COMPLETED
        // 호스트 시계가 뒤로 움직여도 종료는 성공시키고 음수 길이는 저장하지 않습니다.
        endedAt = maxOf(now, requireNotNull(startedAt))
        endReason = null
    }

    fun interrupt(reason: TranscriptionSessionEndReason, now: Instant) {
        require(status == TranscriptionSessionStatus.READY || status == TranscriptionSessionStatus.ACTIVE) {
            "진행 가능한 세션만 중단할 수 있습니다."
        }
        status = TranscriptionSessionStatus.INTERRUPTED
        endedAt = startedAt?.let { maxOf(now, it) } ?: now
        endReason = reason
    }

    companion object {
        val LEASE_TTL: Duration = Duration.ofSeconds(15)

        fun create(noteId: String, startedByUserId: String?, readyExpiresAt: Instant): TranscriptionSession =
            TranscriptionSession(
                id = null,
                noteId = noteId,
                startedByUserId = startedByUserId,
                readyExpiresAt = readyExpiresAt,
                status = TranscriptionSessionStatus.READY,
                startedAt = null,
                endedAt = null,
                endReason = null,
                noteOffsetMs = null,
                anchorAt = null,
                sampleRate = null,
                channelCount = null,
                audioSamples = null,
                captureSpanSamples = null,
                finalChunkSeq = null,
                ownerEpoch = 0,
                leaseUntil = null,
                lastChunkAt = null,
                ownerClientId = null,
                captureOriginSamples = null,
                handoverFromEpoch = null,
                handoverCutMs = null,
                handoverTail = null,
                handoverCutAtEnd = null,
                handoverToEpoch = null,
                handoverHeardMs = null,
                createdAt = null,
                updatedAt = null,
            )

        fun restore(
            id: String,
            noteId: String,
            startedByUserId: String?,
            readyExpiresAt: Instant,
            status: TranscriptionSessionStatus,
            startedAt: Instant?,
            endedAt: Instant?,
            endReason: TranscriptionSessionEndReason?,
            noteOffsetMs: Long?,
            anchorAt: Instant?,
            sampleRate: Int?,
            channelCount: Int?,
            audioSamples: Long?,
            captureSpanSamples: Long?,
            finalChunkSeq: Int?,
            ownerEpoch: Int,
            leaseUntil: Instant?,
            lastChunkAt: Instant?,
            ownerClientId: String?,
            captureOriginSamples: Long?,
            handoverFromEpoch: Int?,
            handoverCutMs: Long?,
            handoverTail: String?,
            handoverCutAtEnd: Boolean?,
            handoverToEpoch: Int?,
            handoverHeardMs: Long?,
            createdAt: Instant,
            updatedAt: Instant,
        ): TranscriptionSession = TranscriptionSession(
            id, noteId, startedByUserId, readyExpiresAt, status, startedAt, endedAt, endReason, noteOffsetMs, anchorAt,
            sampleRate, channelCount, audioSamples, captureSpanSamples, finalChunkSeq, ownerEpoch, leaseUntil,
            lastChunkAt, ownerClientId, captureOriginSamples, handoverFromEpoch, handoverCutMs, handoverTail,
            handoverCutAtEnd, handoverToEpoch, handoverHeardMs, createdAt, updatedAt,
        )
    }
}
